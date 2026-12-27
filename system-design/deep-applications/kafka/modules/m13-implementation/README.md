# M13 · Putting it together — the implementation walkthrough (pseudocode)

> **Module question:** How do all the pieces assemble into a working client and broker?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. Primitives to write first](#1-primitives-to-write-first)
- [2. Request and response header codec](#2-request-and-response-header-codec)
- [3. Record batch encoder and decoder](#3-record-batch-encoder-and-decoder)
- [4. The client: `ApiVersions`, then `Metadata`, then route](#4-the-client-apiversions-then-metadata-then-route)
- [5. A produce trace, with annotated bytes](#5-a-produce-trace-with-annotated-bytes)
- [6. A consume trace, with the group handshake](#6-a-consume-trace-with-the-group-handshake)
- [7. Producer state machine](#7-producer-state-machine)
- [8. Consumer group state machine](#8-consumer-group-state-machine)
- [9. Broker-side partition state machine](#9-broker-side-partition-state-machine)
- [10. Minimal broker loop](#10-minimal-broker-loop)
- [11. Annotated byte samples](#11-annotated-byte-samples)
- [12. Ordered implementation checklist](#12-ordered-implementation-checklist)
- [13. How to use this doc to build the sample implementation](#13-how-to-use-this-doc-to-build-the-sample-implementation)

---

Language-neutral pseudocode. Explicit big-endian arithmetic. The variable names follow [the naming conventions](../m18-appendix/README.md#1-naming-conventions-and-vocabulary) and [M7 The record batch](../m7-record-batch/README.md). A working minimal implementation needs roughly: a big-endian reader/writer, a varint codec, a compact-string/array codec, a tag-buffer codec, a request/response header codec, a record batch encoder + decoder with CRC-32C, a version negotiator, a metadata cache, a per-broker connection pool, and (for a broker) a partition store with a leader flag and an ISR.

## 1. Primitives to write first
```
# ---------- fixed-width, big-endian, no alignment ----------

function writeInt16(output, value):  appendBytes(output, bigEndianBytes(value, 2))
function writeInt32(output, value):  appendBytes(output, bigEndianBytes(value, 4))
function writeInt64(output, value):  appendBytes(output, bigEndianBytes(value, 8))
function writeUint32(output, value): appendBytes(output, bigEndianBytes(value, 4))

function readInt16(input)  -> value: return signedFrom(bigEndianInt(input, 2))
function readInt32(input)  -> value: return signedFrom(bigEndianInt(input, 4))
function readInt64(input)  -> value: return signedFrom(bigEndianInt(input, 8))
function readUint32(input) -> value: return bigEndianInt(input, 4)      # never sign-extend

function readBoolean(input) -> flag:
    return nextOctet(input) != 0                       # any non-zero octet is true

function writeUuid(output, uuidBytes):  appendBytes(output, uuidBytes)   # exactly 16
function readUuid(input) -> uuidBytes:  return takeBytes(input, 16)
```

```
# ---------- varints: zig-zag then LEB128 ----------

function writeVarint(output, signedValue):
    unsignedValue = (signedValue << 1) ^ (signedValue >> 31)      # 32-bit shift
    writeUnsignedVarint(output, unsignedValue)

function writeVarlong(output, signedValue):
    unsignedValue = (signedValue << 1) ^ (signedValue >> 63)      # 64-bit shift
    writeUnsignedVarint(output, unsignedValue)

function writeUnsignedVarint(output, unsignedValue):
    loop:
        lowSevenBits = unsignedValue & 0x7F
        unsignedValue = unsignedValue >> 7
        if unsignedValue == 0: appendOctet(output, lowSevenBits); return
        appendOctet(output, lowSevenBits | 0x80)

function readUnsignedVarint(input) -> unsignedValue:
    unsignedValue = 0; shift = 0
    loop:
        octet = nextOctet(input)
        unsignedValue = unsignedValue | ((octet & 0x7F) << shift)
        if (octet & 0x80) == 0: return unsignedValue
        shift = shift + 7
        if shift > 63: fail("varint longer than 64 bits")

function readVarint(input) -> signedValue:
    unsignedValue = readUnsignedVarint(input)
    return (unsignedValue >> 1) ^ -(unsignedValue & 1)             # undo zig-zag
```

```
# ---------- lengths: the two conventions ----------

function writeString(output, text):                 # STRING
    encoded = utf8Encode(text); writeInt16(output, length(encoded)); appendBytes(output, encoded)
function writeNullableString(output, text):         # NULLABLE_STRING
    if text is null: writeInt16(output, -1)
    else: writeString(output, text)

function readString(input) -> text:
    octetCount = readInt16(input)
    if octetCount < 0: fail("negative length in a non-nullable STRING")
    return utf8Decode(takeBytes(input, octetCount))
function readNullableString(input) -> text or null:
    octetCount = readInt16(input)
    return null if octetCount < 0 else utf8Decode(takeBytes(input, octetCount))

function writeCompactString(output, text):          # COMPACT_STRING
    encoded = utf8Encode(text); writeUnsignedVarint(output, length(encoded) + 1); appendBytes(output, encoded)
function writeCompactNullableString(output, text):  # COMPACT_NULLABLE_STRING
    if text is null: writeUnsignedVarint(output, 0)
    else: writeCompactString(output, text)

function readCompactString(input) -> text:
    storedValue = readUnsignedVarint(input)
    if storedValue == 0: fail("compact null in a non-nullable COMPACT_STRING")
    return utf8Decode(takeBytes(input, storedValue - 1))
function readCompactNullableString(input) -> text or null:
    storedValue = readUnsignedVarint(input)
    return null if storedValue == 0 else utf8Decode(takeBytes(input, storedValue - 1))
```

```
# ---------- arrays ----------

function writeArray(output, elements, writeElement):
    writeInt32(output, length(elements))
    for element in elements: writeElement(output, element)

function writeNullableArray(output, elements, writeElement):
    if elements is null: writeInt32(output, -1)
    else: writeArray(output, elements, writeElement)

function writeCompactArray(output, elements, writeElement):
    writeUnsignedVarint(output, length(elements) + 1)              # null would be 0
    for element in elements: writeElement(output, element)

function readArray(input, readElement) -> elements:
    elementCount = readInt32(input)
    if elementCount < 0: fail("null where a non-nullable ARRAY was expected")
    return [ readElement(input) for _ in range(elementCount) ]

function readCompactArray(input, readElement) -> elements or null:
    storedValue = readUnsignedVarint(input)
    if storedValue == 0: return null
    return [ readElement(input) for _ in range(storedValue - 1) ]
```

```
# ---------- tag buffers (KIP-482) ----------

function writeTagBuffer(output, taggedFieldList):        # taggedFieldList = [(tag, payloadBytes)]
    sorted = taggedFieldList sorted by tag ascending
    writeUnsignedVarint(output, length(sorted))
    for (tag, payloadBytes) in sorted:
        writeUnsignedVarint(output, tag)
        writeUnsignedVarint(output, length(payloadBytes))
        appendBytes(output, payloadBytes)

function readTagBuffer(input) -> taggedFieldList:
    taggedFieldCount = readUnsignedVarint(input)
    taggedFieldList = []
    previousTag = -1
    repeat taggedFieldCount times:
        tag = readUnsignedVarint(input)
        if tag <= previousTag: fail("tagged fields must be in ascending tag order")
        previousTag = tag
        payloadSize = readUnsignedVarint(input)
        append(taggedFieldList, (tag, takeBytes(input, payloadSize)))
    return taggedFieldList

function skipUnknownTags(taggedFieldList, knownTags):
    return [ (tag, payload) for (tag, payload) in taggedFieldList if tag in knownTags ]
```

**An empty tag buffer is one octet: `writeUnsignedVarint(output, 0)`.** That is the `00` you will see at the end of every flexible struct.

## 2. Request and response header codec
```
function headerVersionFor(requestApiKey, requestApiVersion) -> headerVersion:
    # the schema's "headerVersions" map; e.g. Produce: 0-8 => 1, 9-13 => 2
    return thatRequestApisHeaderVersionMap(requestApiVersion)

function messageIsFlexible(requestApiKey, requestApiVersion) -> flag:
    # the schema's "flexibleVersions" string; e.g. Produce: "9+"
    return requestApiVersion >= firstFlexibleVersion(requestApiKey)

function encodeRequestHeader(output, requestApiKey, requestApiVersion, correlationId, clientId):
    writeInt16(output, requestApiKey)
    writeInt16(output, requestApiVersion)
    writeInt32(output, correlationId)
    headerVersion = headerVersionFor(requestApiKey, requestApiVersion)
    if headerVersion >= 1:
        writeNullableString(output, clientId)        # NOT compact, even at header v2
    if headerVersion >= 2:
        writeTagBuffer(output, [])                   # empty => one octet 0x00

function encodeRequest(requestApiKey, requestApiVersion, correlationId, clientId, bodyWriter) -> bytes:
    payload = newBuffer()
    encodeRequestHeader(payload, requestApiKey, requestApiVersion, correlationId, clientId)
    bodyWriter(payload)
    return int32Bytes(length(payload)) + payload     # the 4-byte size prefix
```

```
function decodeRequest(input) -> (header, bodyCursor):
    initialOffset = input.position
    requestApiKey    = readInt16(input)
    requestApiVersion = readInt16(input)
    apiDescription = lookUpApiDescription(requestApiKey)
    if apiDescription is unknown: fail("unknown api key; close the connection")

    if not versionIsSupported(apiDescription, requestApiVersion):
        headerVersion = 1                          # the fields common to every header
    else:
        headerVersion = headerVersionFor(requestApiKey, requestApiVersion)

    input.position = initialOffset                 # re-read with the right shape
    header = {
        requestApiKey, requestApiVersion,
        correlationId:      readInt32(input),
        clientId:           readNullableString(input) if headerVersion >= 1 else "",
    }
    if header.clientId is null: header.clientId = ""          # null == empty
    if headerVersion >= 2:
        header.taggedFieldList = readTagBuffer(input)
    return (header, input)
```

```
function encodeResponse(correlationId, responseHeaderVersion, bodyWriter) -> bytes:
    payload = newBuffer()
    writeInt32(payload, correlationId)
    if responseHeaderVersion >= 1:
        writeTagBuffer(payload, [])                 # response header v1 adds the buffer
    bodyWriter(payload)
    return int32Bytes(length(payload)) + payload
```

**The rule that has no exception: `responseHeaderVersion` is chosen by the API *and* the message version, not by the client.** From `RequestContext.responseHeader`:

```
function responseHeaderVersionFor(apiDescription, responseVersion) -> headerVersion:
    return apiDescription.responseHeaderVersions[responseVersion]
```

and `ApiVersionsResponse` declares `"headerVersions": { "0+": "0" }` — so it is **always** 0, even at body version 3, 4, 5 or 6.

## 3. Record batch encoder and decoder
First, CRC-32C, which everything else depends on:

```
constant CRC32C_REFLECTED_POLYNOMIAL = 0x82F63B78

function buildCrc32cTable() -> table:
    table = []
    for byteValue from 0 to 255:
        remainder = byteValue
        repeat 8 times:
            if (remainder & 1) != 0: remainder = (remainder >> 1) XOR 0x82F63B78
            else:                    remainder = remainder >> 1
        append(table, remainder)
    return table

function crc32c(dataBytes) -> unsignedValue:
    crc = 0xFFFFFFFF
    for octet in dataBytes:
        crc = table[(crc XOR octet) & 0xFF] XOR (crc >> 8)
    return crc XOR 0xFFFFFFFF
```

**Self-test before you go further:** `crc32c(ascii("123456789"))` must be `0xE3069283`. If it is not, nothing else in this chapter will be correct.

```
function encodeRecord(offsetDelta, timestampDeltaMilliseconds, keyBytes, valueBytes, headerList) -> bytes:
    body = newBuffer()
    appendOctet(body, 0)                                        # attributes: all bits unused
    writeVarlong(body, timestampDeltaMilliseconds)
    writeVarint(body, offsetDelta)
    writeVarint(body, -1 if keyBytes is null else length(keyBytes))
    if keyBytes is not null: appendBytes(body, keyBytes)
    writeVarint(body, -1 if valueBytes is null else length(valueBytes))
    if valueBytes is not null: appendBytes(body, valueBytes)
    writeVarint(body, length(headerList))
    for (headerKey, headerValue) in headerList:
        writeVarint(body, length(headerKey)); appendBytes(body, headerKey)
        writeVarint(body, -1 if headerValue is null else length(headerValue))
        if headerValue is not null: appendBytes(body, headerValue)
    return writeVarint(value = length(body)) + body
```

```
function encodeRecordBatch(batch, compressionCodec) -> bytes:
    recordsRegion = concatenate( encodeRecord(record.offsetDelta,
                                             record.timestampMilliseconds - batch.baseTimestampMilliseconds,
                                             record.keyBytes, record.valueBytes, record.headerList)
                                 for record in batch.recordList )
    if compressionCodec != CODEC_NONE:
        recordsRegion = compress(compressionCodec, recordsRegion)

    attributesBitField = compressionCodec                                  # bits 0-2
                       | (batch.timestampTypeIsLogAppend ?   0x0008 : 0)
                       | (batch.belongsToTransaction    ?   0x0010 : 0)
                       | (batch.isControlBatch          ?   0x0020 : 0)
                       | (batch.hasDeleteHorizon        ?   0x0040 : 0)

    crcCoveredRegion = newBuffer()
    writeInt16(crcCoveredRegion, attributesBitField)          # <-- CRC COVERAGE STARTS HERE
    writeInt32(crcCoveredRegion, batch.recordCount - 1)       # lastOffsetDelta
    writeInt64(crcCoveredRegion, batch.baseTimestampMilliseconds)
    writeInt64(crcCoveredRegion, batch.maxTimestampMilliseconds)
    writeInt64(crcCoveredRegion, batch.producerId)            # -1 if none
    writeInt16(crcCoveredRegion, batch.producerEpoch)         # -1 if none
    writeInt32(crcCoveredRegion, batch.baseSequence)          # -1 if none
    writeInt32(crcCoveredRegion, batch.recordCount)
    appendBytes(crcCoveredRegion, recordsRegion)

    afterLengthField = newBuffer()
    writeInt32(afterLengthField, batch.partitionLeaderEpoch)  # -1 from a producer
    appendOctet(afterLengthField, 2)                          # magicByte
    writeUint32(afterLengthField, crc32c(crcCoveredRegion))
    appendBytes(afterLengthField, crcCoveredRegion)

    batchBytes = newBuffer()
    writeInt64(batchBytes, batch.baseOffset)                  # -1 from a producer
    writeInt32(batchBytes, length(afterLengthField))          # batchLength
    appendBytes(batchBytes, afterLengthField)
    return batchBytes
```

```
function decodeRecordBatch(input) -> batch:
    batchBaseOffset        = readInt64(input)
    batchLength            = readInt32(input)
    batchEndOffset         = input.position + batchLength
    partitionLeaderEpoch   = readInt32(input)
    magicByte              = readInt8(input)
    if magicByte != 2: fail("legacy message set (magic " + magicByte + "); decode separately")

    crcOffset = input.position
    storedCrc = readUint32(input)
    attributesBitField = readInt16(input)
    lastOffsetDelta    = readInt32(input)
    baseTimestampMs    = readInt64(input)
    maxTimestampMs     = readInt64(input)
    producerId         = readInt64(input)
    producerEpoch      = readInt16(input)
    baseSequence       = readInt32(input)
    recordCount        = readInt32(input)

    recordsRegion = takeBytes(input, batchEndOffset - input.position)
    if crc32c(bytesFrom(crcOffset + 4) .. bytesFrom(batchEndOffset)) != storedCrc:
        fail("CORRUPT_MESSAGE")
    if compressionCodec(attributesBitField) != CODEC_NONE:
        recordsRegion = decompress(compressionCodec(attributesBitField), recordsRegion)

    recordList = []
    regionCursor = cursorOver(recordsRegion)
    while regionCursor is not at the end:
        append(recordList, decodeRecord(regionCursor))
    if length(recordList) != recordCount: fail("record count does not match the header")
    return batch { batchBaseOffset, partitionLeaderEpoch, attributesBitField, producerId,
                   producerEpoch, baseSequence, lastOffsetDelta, baseTimestampMs, recordList }
```

```
function decodeRecord(input) -> record:
    bodySize       = readVarint(input)
    bodyEnd        = input.position + bodySize
    appendOctet    = readInt8(input)                     # attributes, unused
    timestampDelta = readVarlong(input)
    offsetDelta    = readVarint(input)
    keyLength      = readVarint(input)
    keyBytes       = null if keyLength < 0 else takeBytes(input, keyLength)
    valueLength    = readVarint(input)
    valueBytes     = null if valueLength < 0 else takeBytes(input, valueLength)
    headerCount    = readVarint(input)
    headerList     = []
    repeat headerCount times:
        headerKeyLength   = readVarint(input)
        headerKeyBytes    = takeBytes(input, headerKeyLength)
        headerValueLength = readVarint(input)
        headerValueBytes  = null if headerValueLength < 0 else takeBytes(input, headerValueLength)
        append(headerList, (headerKeyBytes, headerValueBytes))
    if input.position != bodyEnd: fail("record length disagrees with the record body")
    return record { offsetDelta, timestampDelta, keyBytes, valueBytes, headerList }
```

**Two decoding rules that a batch decoder must enforce:**

- **`input.position == bodyEnd` after each record.** The `length` field is a self-check; a mismatch means your varint decoder or your key/value length handling is wrong.
- **`length(recordList) == recordCount`.** This is the exact check the broker performs on a produce ([M7 §5 What exactly gets compressed](../m7-record-batch/README.md#5-what-exactly-gets-compressed)), and it is what catches a compression bug.

## 4. The client: `ApiVersions`, then `Metadata`, then route
```
function openConnection(brokerHostName, brokerPort, listenerSecurityProtocol) -> connection:
    socket = tcpConnect(brokerHostName, brokerPort)
    if listenerSecurityProtocol in {SSL, SASL_SSL}: socket = tlsHandshake(socket)
    connection = connectionState { socket, nextCorrelationId: 1, pendingRequests: {} }
    return connection

function sendAndAwaitResponse(connection, requestApiKey, requestApiVersion, bodyWriter) -> bodyCursor:
    correlationId = connection.nextCorrelationId
    connection.nextCorrelationId = connection.nextCorrelationId + 1
    requestBytes = encodeRequest(requestApiKey, requestApiVersion, correlationId, clientId, bodyWriter)
    sendAll(connection.socket, requestBytes)
    if requestApiKey == PRODUCE and acksModeInBody == 0: return nothing      # no response
    responseSizeBytes = readInt32(connection.socket)                          # blocks
    responsePayload = readExactly(connection.socket, responseSizeBytes)
    cursor = cursorOver(responsePayload)
    responseCorrelationId = readInt32(cursor)
    if responseCorrelationId != correlationId: fail("responses out of order")
    if responseHeaderVersionFor(requestApiKey, requestApiVersion) >= 1:
        readTagBuffer(cursor)
    return cursor
```

```
function bootstrap(bootstrapAddressList, subscribedTopicNames) -> clusterMetadata:
    for address in bootstrapAddressList:
        try: connection = openConnection(address.host, address.port, address.securityProtocol)
        catch: continue
        supportedApiList = negotiateApiVersions(connection)         # see below
        if address requires SASL: authenticate(connection, supportedApiList)
        clusterMetadata = fetchMetadata(connection, subscribedTopicNames, supportedApiList)
        return clusterMetadata
    fail("no bootstrap broker answered")
```

```
function negotiateApiVersions(connection) -> supportedApiList:
    cursor = sendAndAwaitResponse(connection, API_KEY_API_VERSIONS, 0, writeNothing)
    errorCode       = readInt16(cursor)
    if errorCode == UNSUPPORTED_VERSION:                 # KIP-511: the body IS a v0 response
        supportedApiList = readApiVersionArray(cursor)
        highestWeBothSpeak = min(highestWeSpeak(API_KEY_API_VERSIONS),
                                 maxVersionOf(supportedApiList, API_KEY_API_VERSIONS))
        cursor = sendAndAwaitResponse(connection, API_KEY_API_VERSIONS, highestWeBothSpeak, ...)
        errorCode = readInt16(cursor)
    if errorCode != NONE: fail("ApiVersions failed with error " + errorCode)

    # remember: the response header is ALWAYS v0 for ApiVersions, at every body version.
    # the body layout depends on the version above.
    markUnreadTailOf(cursor)
    return supportedApiList
```

```
function fetchMetadata(connection, topicNames, supportedApiList) -> clusterMetadata:
    requestApiVersion = chooseVersion(API_KEY_METADATA, supportedApiList)
    cursor = sendAndAwaitResponse(connection, API_KEY_METADATA, requestApiVersion, function(output):
        if requestApiVersion <= 0:
            writeArray(output, topicNames, writeString)          # [] means ALL at v0
        else:
            writeNullableArray(output, topicNames or NULL, ...)  # NULL means ALL at v1+
        if requestApiVersion >= 4: writeBoolean(output, false)   # allowAutoTopicCreationFlag
        if requestApiVersion >= 8: writeBoolean(output, false)   # includeTopicAuthorizedOperationsFlag
        if 8 <= requestApiVersion <= 10: writeBoolean(output, false)
    )
    # ... decode: brokers[], clusterId, controllerId, topics[].partitions[].leaderId/leaderEpoch
    return clusterMetadata { brokerById, topicMetadataByName, controllerId }
```

```
function leaderConnectionFor(clusterMetadata, topicName, partitionIndex) -> connection:
    partitionMetadata = clusterMetadata.topicMetadataByName[topicName].partitions[partitionIndex]
    if partitionMetadata.leaderId == -1: fail(LEADER_NOT_AVAILABLE)      # refresh metadata, retry
    broker = clusterMetadata.brokerById[partitionMetadata.leaderId]
    return connectionPool.connectionTo(broker.brokerHostName, broker.brokerPort)
```

**Three rules that make the difference between a demo and a client:**

- **Cache metadata, refresh on error, never poll.** [M5 §5 Keeping the map fresh](../m5-conversation/README.md#5-keeping-the-map-fresh--caching-refreshing-and-routing) has the design doc's reasoning.
- **One connection per broker, reused by every API.** `correlationId` is per connection; a partition's leader does not get its own socket for produce and another for fetch.
- **Re-negotiate `ApiVersions` on every new connection.** "Supported API versions obtained from a broker are only valid for the connection on which that information is obtained."

## 5. A produce trace, with annotated bytes
A single record, key `"k"`, value `"hello"`, no compression, idempotence off (`producerId = -1`). Topic `orders`, partition 0, `acksMode = -1`, `requestTimeoutMilliseconds = 30000`, `clientId = "notes-client"`, `correlationId = 5`.

**Step 1 — the client has already done `ApiVersions` and `Metadata` ([§4 The client: `ApiVersions`, then `Metadata`, then route](#4-the-client-apiversions-then-metadata-then-route)), and knows broker 1 at `broker-1:9092` leads `orders` partition 0.**

**Step 2 — the record batch. 74 bytes.**

```
00 00 00 00 00 00 00 00 00 00 00 3e 00 00 00 00
02 36 ff 4d c3 00 00 00 00 00 00 00 00 01 8b cf
e5 68 00 00 00 01 8b cf e5 68 00 ff ff ff ff ff
ff ff ff ff ff ff ff ff ff 00 00 00 01 18 00 00
00 02 6b 0a 68 65 6c 6c 6f 00
```

| Octets | Value | Field |
|---|---|---|
| `00 00 00 00 00 00 00 00` | 0 | `baseOffset` — from a producer this is a placeholder |
| `00 00 00 3e` | 62 | `batchLength` — 62 bytes follow **this** field |
| `00 00 00 00` | 0 | `partitionLeaderEpoch` — placeholder; the leader fills it |
| `02` | 2 | `magicByte` — record batch v2 |
| `36 ff 4d c3` | `0x36ff4dc3` | `crc32cValue` over the 53 bytes that follow |
| `00 00` | 0 | `attributesBitField` — no compression, CreateTime, not transactional, not a control batch |
| `00 00 00 00` | 0 | `lastOffsetDelta` — one record, so the last delta is 0 |
| `00 00 01 8b cf e5 68 00` | 1700000000000 | `baseTimestampMilliseconds` |
| `00 00 01 8b cf e5 68 00` | 1700000000000 | `maxTimestampMilliseconds` |
| `ff ff ff ff ff ff ff ff` | -1 | `producerId` — no idempotence |
| `ff ff` | -1 | `producerEpoch` — no idempotence |
| `ff ff ff ff` | -1 | `baseSequence` — no idempotence |
| `00 00 00 01` | 1 | `recordCount` |
| `18` | 24 → **12** | record `length` = zig-zag varint; 12 is the body size in bytes |
| `00` | 0 | record `attributes` (unused) |
| `00` | 0 | `timestampDelta` — 1700000000000 − 1700000000000 |
| `00` | 0 | `offsetDelta` — 0 |
| `02` | 2 → **1** | `keyLength` = zig-zag varint **1** |
| `6b` | `k` | key |
| `0a` | 10 → **5** | `valueLength` = zig-zag varint **5** |
| `68 65 6c 6c 6f` | `hello` | value |
| `00` | 0 | `headersCount` |

Two things in this sample are worth doing arithmetic on, because they are where implementations break:

- **`18` is not 24 bytes of record.** It is the zig-zag varint for **12**. The record body is `00 00 00 02 6b 0a 68 65 6c 6c 6f 00` — count them: 12.
- **`batchLength = 62 = totalLength − 12`**, and `totalLength = 74`. Equivalently, `batchLength = 49 (header after batchLength) + 13 (the record)`. The `12` is `baseOffset` (8) + `batchLength` (4).

**Step 3 — the `Produce` request. 132 bytes.**

```
00 00 00 80 00 00 00 03 00 00 00 05 00 0c 6e 6f
74 65 73 2d 63 6c 69 65 6e 74 ff ff ff ff 00 00
75 30 00 00 00 01 00 06 6f 72 64 65 72 73 00 00
00 01 00 00 00 00 00 00 00 4a 00 00 00 00 00 00
00 00 00 00 00 3e 00 00 00 00 02 36 ff 4d c3 00
00 00 00 00 00 00 00 01 8b cf e5 68 00 00 00 01
8b cf e5 68 00 ff ff ff ff ff ff ff ff ff ff ff
ff ff ff 00 00 00 01 18 00 00 00 02 6b 0a 68 65
6c 6c 6f 00
```

| Octets | Value | Field |
|---|---|---|
| `00 00 00 80` | 128 | `requestSizeBytes` — the 128 bytes that follow |
| `00 00` | 0 | `requestApiKey` = Produce |
| `00 03` | 3 | `requestApiVersion` — v3, so header v1 and message format v2 |
| `00 00 00 05` | 5 | `correlationId` |
| `00 0c` + 12 octets | `notes-client` | `clientId` (nullable, **not** compact) |
| `ff ff` | -1 | `transactionalId` = null |
| `ff ff` | -1 | `acksMode` = all |
| `00 00 75 30` | 30000 | `requestTimeoutMilliseconds` |
| `00 00 00 01` | 1 | `topicProduceDataList` count |
| `00 06` + 6 octets | `orders` | `topicName` |
| `00 00 00 01` | 1 | `partitionProduceDataList` count |
| `00 00 00 00` | 0 | `partitionIndex` |
| `00 00 00 4a` | 74 | `recordBatchBytes` length — the batch of step 2, unchanged |
| … 74 octets | | the record batch |

**Note the nesting**: the batch's own `00 00 00 3e` at offset 8 inside it is the *second* length prefix you meet. Header is 22 octets (offsets 4–25); body is 106 (26–131); 4 + 128 = 132.

**Step 4 — the `Produce` response. 50 bytes.**

```
00 00 00 2e 00 00 00 05 00 00 00 01 00 06 6f 72
64 65 72 73 00 00 00 01 00 00 00 00 00 00 00 00
00 00 00 00 00 00 ff ff ff ff ff ff ff ff 00 00
00 00
```

| Octets | Value | Field |
|---|---|---|
| `00 00 00 2e` | 46 | `responseSizeBytes` |
| `00 00 00 05` | 5 | `correlationId` — matches the request, so this is our answer |
| `00 00 00 01` | 1 | `topicProduceResponseList` count |
| `00 06` + 6 octets | `orders` | `topicName` |
| `00 00 00 01` | 1 | `partitionProduceResponseList` count |
| `00 00 00 00` | 0 | `partitionIndex` |
| `00 00` | 0 | `errorCode` = NONE |
| `00 00 00 00 00 00 00 00` | 0 | `baseOffset` — **the record is at offset 0** |
| `ff ff ff ff ff ff ff ff` | -1 | `logAppendTimeMilliseconds` — CreateTime, so "not applicable" |
| `00 00 00 00` | 0 | `throttleTimeMilliseconds` |

**And a flexible-version variant, to show what the compact encoding costs and saves.** The same batch at `Produce` **v9** (request header v2, compact body, empty tag buffers):

```
00 00 00 79 00 00 00 09 00 00 00 0e 00 0c 6e 6f
74 65 73 2d 63 6c 69 65 6e 74 00 00 ff ff 00 00
75 30 02 07 6f 72 64 65 72 73 02 00 00 00 4b 00
...
```

- **125 bytes instead of 132** — the 7-byte saving comes only from the compact strings and arrays. The batch itself is byte-identical, which is the point: the record format does not change with the API version.
- `00 02` after `clientId` is the **request header's empty tag buffer** — one octet, `00`, then nothing else.
- `00 00` after `clientId` is the header's tag buffer at offset 22, and the `00 00` you then see at offsets 24–25 is `transactionalId = null` as `COMPACT_NULLABLE_STRING`: a single varint `0`. **Two adjacent `00 00` pairs with different meanings** is the best illustration of why the schema, not intuition, drives a decoder.
- `02 07 6f 72 64 65 72 73` is not one field but three: `02` is the `topicProduceDataList` **compact array** count (`length + 1` = 2, so one topic), `07` is the `COMPACT_STRING` length (`length + 1` = 7, so six octets), and `6f 72 64 65 72 73` is `orders`.
- `02 00 00 00 00 4b` is the single partition: `02` is the **compact array** count (one partition), `00 00 00 4b`… **no**: `00 00 00 00` is `partitionIndex` = 0 and `4b` is `COMPACT_NULLABLE_BYTES`'s `length + 1` for the records, i.e. 74 + 1 = 75. The batch that follows is the same 74 bytes.
  <span style="color:red">**Error:** the byte note this line belongs to is garbled: it has a leftover `… **no**:` mid-sentence. Fix: rewrite it as: `02` is the compact array count (one partition); `00 00 00 00` is `partitionIndex` = 0; `4b` is the `COMPACT_NULLABLE_BYTES` length + 1 for the records, i.e. 74 + 1 = 75. The batch that follows is 74 bytes.</span>
- The three trailing `00` octets after the batch are the partition's, the topic's and the body's empty tag buffers. [§11 Annotated byte samples](#11-annotated-byte-samples) labels every one of them.

## 6. A consume trace, with the group handshake
Topic `orders`, partition 0, group `orders-group`, one member, `cooperative-sticky` as the only candidate protocol. `clientId = "notes-client"`; correlation ids 7 through 12.

```
 7  FindCoordinator  key 10 v1   → broker-1:9092  (the group coordinator)
 8  JoinGroup        key 11 v5   → memberId "", member "notes-client-1" becomes leader, generationId 2
 9  SyncGroup        key 14 v3   → leader sends the assignment; follower would send an empty list
10  (steady state)   Heartbeat    key 12 v3   every heartbeatIntervalMilliseconds
11  OffsetCommit     key 8  v5   → committedOffset 1 for orders/0
12  OffsetFetch      key 9  v5   → read it back
 6  Fetch            key 1  v11  → fetchOffset 0, partitionMaxBytes 1048576
```

**`FindCoordinator` request v1 (41 bytes) and response (34 bytes).**

```
request:
00 00 00 25 00 0a 00 01 00 00 00 07 00 0c 6e 6f
74 65 73 2d 63 6c 69 65 6e 74 00 0c 6f 72 64 65
72 73 2d 67 72 6f 75 70 00

response:
00 00 00 1e 00 00 00 07 00 00 00 00 00 00 ff ff
00 00 00 01 00 08 62 72 6f 6b 65 72 2d 31 00 00
23 84
```

- Request body: `00 0c` + `orders-group` (12 octets) is `coordinatorKey`, and the final `00` is `coordinatorKeyType = 0` (group). **`coordinatorKeyType` is one octet and easy to forget**; forgetting it makes the request one byte short and the broker answer `INVALID_REQUEST`.
- Response body: `00 00` `errorCode` = NONE; `ff ff` `errorMessage` = null (`NULLABLE_STRING`); `00 00 00 01` `coordinatorBrokerId` = 1; `00 08 62 72 6f 6b 65 72 2d 31` `"broker-1"`; `00 00 23 84` `coordinatorPort` = 9092.

**`JoinGroup` request v5 (108 bytes), first round, empty `memberId`.**

```
00 00 00 68 00 0b 00 05 00 00 00 08 00 0c 6e 6f
74 65 73 2d 63 6c 69 65 6e 74 00 0c 6f 72 64 65
72 73 2d 67 72 6f 75 70 00 00 af c8 00 04 93 e0
00 00 ff ff 00 08 63 6f 6e 73 75 6d 65 72 00 00
00 01 00 12 63 6f 6f 70 65 72 61 74 69 76 65 2d
73 74 69 63 6b 79 00 00 00 12 00 00 00 00 00 01
00 06 6f 72 64 65 72 73 ff ff ff ff
```

| Octets | Value | Field |
|---|---|---|
| `00 0c` + `orders-group` | | `consumerGroupId` |
| `00 00 af c8` | 45000 | `sessionTimeoutMilliseconds` |
| `00 04 93 e0` | 300000 | `rebalanceTimeoutMilliseconds` |
| `00 00` | "" | `memberId` — **empty, so this is a first join** |
| `ff ff` | null | `groupInstanceId` |
| `00 08` + `consumer` | | `groupProtocolType` |
| `00 00 00 01` | 1 | `protocolCandidates` count |
| `00 12` + `cooperative-sticky` | 18 octets | `assignorName` |
| `00 00 00 12` | 18 | `subscriptionMetadataBytes` length |
| `00 00` | 0 | the subscription's `version` |
| `00 00 00 01` | 1 | its `topics` count |
| `00 06` + `orders` | | its topic name |
| `ff ff ff ff` | -1 | its `userData` = null |

**The 18 metadata bytes are entirely opaque to the broker** — that is [M9 §7 Inside the opaque blobs](../m9-consuming/README.md#7-inside-the-opaque-blobs--the-assignment-bytes), on the wire.

**`Fetch` request v11 (101 bytes) and response (146 bytes, one record).**

```
request:
00 00 00 61 00 01 00 0b 00 00 00 06 00 0c 6e 6f
74 65 73 2d 63 6c 69 65 6e 74 ff ff ff ff 00 00
01 f4 00 00 00 01 03 20 00 00 00 00 00 00 00 ff
ff ff ff 00 00 00 01 00 06 6f 72 64 65 72 73 00
00 00 01 00 00 00 00 ff ff ff ff 00 00 00 00 00
00 00 00 ff ff ff ff ff ff ff ff 00 10 00 00 00
00 00 00 00 00

response:
00 00 00 8e 00 00 00 06 00 00 00 00 00 00 00 00
00 00 00 00 00 01 00 06 6f 72 64 65 72 73 00 00
00 01 00 00 00 00 00 00 00 00 00 00 00 00 00 01
ff ff ff ff ff ff ff ff 00 00 00 00 00 00 00 00
00 00 00 00 00 00 00 4a 00 00 00 00 00 00 00 00
00 00 00 3e 00 00 00 00 02 36 ff 4d c3 00 00 00
00 00 00 00 00 01 8b cf e5 68 00 00 00 01 8b cf
e5 68 00 ff ff ff ff ff ff ff ff ff ff ff ff ff
ff 00 00 00 01 18 00 00 00 02 6b 0a 68 65 6c 6c
6f 00
```

| Request octets | Value | Field |
|---|---|---|
| `ff ff ff ff` | -1 | `replicaBrokerId` — **a consumer** |
| `00 00 01 f4` | 500 | `maxWaitMilliseconds` |
| `00 00 00 01` | 1 | `minBytesToWaitFor` |
| `03 20 00 00` | 52428800 | `maxResponseBytes` |
| `00` | 0 | `isolationLevel` = read_uncommitted |
| `00 00 00 00` | 0 | `fetchSessionId` — "no session" |
| `ff ff ff ff` | -1 | `fetchSessionEpoch` — ignore epochs |
| `00 00 00 01` | 1 | `topicsToFetch` count |
| `00 06` + `orders` | | `topicName` |
| `00 00 00 01` | 1 | `partitionsToFetch` count |
| `00 00 00 00` | 0 | `partitionIndex` |
| `ff ff ff ff` | -1 | `currentLeaderEpoch` — "I do not know a better one" |
| `00 00 00 00 00 00 00 00` | 0 | `fetchOffset` |
| `ff ff ff ff ff ff ff ff` | -1 | `logStartOffset` — ignored for a consumer |
| `00 10 00 00` | 1048576 | `partitionMaxBytes` |
| `00 00 00 00` | 0 | `forgottenTopicPartitions` count |
| `00 00` | "" | `consumerRackId` |

| Response octets | Value | Field |
|---|---|---|
| `00 00 00 00` | 0 | `throttleTimeMilliseconds` |
| `00 00` | 0 | `requestErrorCode` |
| `00 00 00 00` | 0 | `fetchSessionId` |
| `00 00 00 01` | 1 | `topicResponses` count |
| `00 06` + `orders` | | `topicName` |
| `00 00 00 01` | 1 | `partitionResponses` count |
| `00 00 00 00` | 0 | `partitionIndex` |
| `00 00` | 0 | `errorCode` |
| `00 00 00 00 00 00 00 01` | 1 | `highWatermark` — one record is committed |
| `ff ff ff ff ff ff ff ff` | -1 | `lastStableOffset` — this sample writes the placeholder `-1` to show that the field is present and 8 octets wide; a real broker returns the actual LSO (equal to `highWatermark` when no transaction is open), and a broker older than **Fetch response v4** omits the field altogether |
| `00 00 00 00 00 00 00 00` | 0 | `logStartOffset` |
| `00 00 00 00` | 0 | `abortedTransactionList` count — an empty array, not null |
| `00 00 00 4a` | 74 | `recordBatchBytes` length |
| … 74 octets | | the batch from [§5 A produce trace, with annotated bytes](#5-a-produce-trace-with-annotated-bytes), byte for byte |

**This is the single most important observation in the chapter:** the 74 bytes the consumer receives are the exact 74 bytes the producer sent. The broker did not re-encode them; it could not have, because it never decompressed them.

## 7. Producer state machine
```
                      ┌──────────────────────────────────────────┐
                      │  Uninitialised                           │
                      └───────────────┬──────────────────────────┘
        enable.idempotence=false      │      enable.idempotence=true
        or transactionalId is null    │      or transactionalId is set
                      ┌───────────────┴───────────────┐
                      ▼                               ▼
            ┌───────────────────┐         ┌─────────────────────────┐
            │ NoProducerId      │         │ InitProducerIdPending   │
            │ producerId = -1   │         │ request in flight       │
            └─────────┬─────────┘         └───────────┬─────────────┘
                      │                               │
                      │              ┌────────────────┴──────────────┐
                      │              │ FENCED / INVALID_EPOCH        │ errorCode != NONE
                      │              ▼                               ▼
                      │      ┌──────────────────┐        ┌──────────────────────┐
                      │      │ ReinitRequired   │        │ Failed               │
                      │      │ drop + re-init   │        └──────────────────────┘
                      │      └──────────────────┘
                      ▼                               ▼
            ┌─────────────────────────────────────────────────────────┐
            │ ReadyToProduce                                          │
            │   per (topic, partition): nextSequenceNumber            │
            │   batches sealed, sent, awaiting acksMode replies       │
            └───────┬───────────────────────────┬─────────────────────┘
                    │ transactionalId == null   │ transactionalId != null
                    ▼                           ▼
            ┌──────────────────┐      ┌─────────────────────────┐
            │ (produce loop)   │      │ TxnEmpty                │
            └──────────────────┘      │ begin: AddPartitionsTxn │
                                      └───────────┬─────────────┘
                                                  ▼
                                      ┌─────────────────────────┐
                                      │ TxnInTransaction        │
                                      │ Produce with txn flag   │
                                      │ AddOffsetsTxn optional  │
                                      └───────────┬─────────────┘
                                                  │ EndTxn(committed=?)
                                                  ▼
                                      ┌─────────────────────────┐
                                      │ TxnEnding               │
                                      │ markers written server  │
                                      └───────────┬─────────────┘
                                                  │ CONCURRENT_TRANSACTIONS → retry
                                                  ▼
                                                TxnEmpty
```

The rules that the diagram does not show:

- **`nextSequenceNumber` is per (topic, partition) and is bumped only when a batch is *sent*.** A batch abandoned before send must not consume sequence numbers, or the broker will see a gap and answer `OUT_OF_ORDER_SEQUENCE_NUMBER`.
- **A retry reuses the same `baseSequence` and the same bytes.** That is the entire dedupe mechanism: the broker recognises the identical `(producerId, producerEpoch, baseSequence, lastSequence)` tuple.
- **`INVALID_PRODUCER_EPOCH` (47) and `PRODUCER_FENCED` (90) are terminal for the instance.** A new `transactionalId` holder has taken over; the old producer must stop, not retry.
- **`UNKNOWN_PRODUCER_ID` (59) is recoverable**: re-`InitProducerId` and reset the sequences. The alternative — a sequence from before retention deleted the state — can never be deduplicated.
- **A producer with `enable.idempotence=true` must never have more than 5 requests in flight** ([M8 §5 A retry that must not duplicate](../m8-producing/README.md#5-a-retry-that-must-not-duplicate--idempotence)), so the "awaiting acksMode replies" set is bounded at five.

## 8. Consumer group state machine
A member's own view of the classic protocol:

```
  ┌──────────────────┐
  │ NotAMember       │  memberId = "", generationId = -1
  └────────┬─────────┘
           │ JoinGroup(memberId="", protocolCandidates)
           ▼
  ┌──────────────────────────────┐   MEMBER_ID_REQUIRED (79)
  │ JoiningFirstRound            ├──────────────────────────► re-send JoinGroup with the
  └────────┬─────────────────────┘                            suggested memberId (join v4+)
           │ JoinGroup response, errorCode = NONE
           ▼
  ┌──────────────────────────────┐   REBALANCE_IN_PROGRESS (27) / ILLEGAL_GENERATION (22)
  │ JoiningAssigned              │◄───────────────────────────────────────────────────────┐
  │ memberId, generationId known │                                                        │
  └────────┬─────────────────────┘                                                        │
           │ if amGroupLeader: run the assignor on the returned Members[]                   │
           │ SyncGroup(assignments)   else SyncGroup(assignments = [])                       │
           ▼                                                                                │
  ┌──────────────────────────────┐   Heartbeat response: REBALANCE_IN_PROGRESS              │
  │ Stable                       ├─────────────────────────────────────────────────────────┤
  │ assignment known             │   or ILLEGAL_GENERATION                                  │
  │ Fetch / OffsetCommit allowed │                                                         │
  └────────┬─────────────────────┘                                                         │
           │ subscription changed, or partitions lost, or metadata updated                  │
           └──────────────────────────────────────────────────────────────────────────────►┘
  ┌──────────────────────────────┐
  │ Leaving                      │  LeaveGroup(memberId) on shutdown
  └──────────────────────────────┘
```

The **coordinator's** state machine is the five states of [M9 §6 What the coordinator does between requests](../m9-consuming/README.md#6-what-the-coordinator-does-between-requests--the-classic-group-state-machine), and the member's machine must be written to match it exactly:

- **A member that is in `JoiningAssigned` is holding a parked `SyncGroup`.** Its only legal action is to wait.
- **`REBALANCE_IN_PROGRESS` (27) is the normal, expected answer** to a heartbeat during a rebalance. It is not an error to log loudly.
- **`UNKNOWN_MEMBER_ID` (25) on a heartbeat means the coordinator evicted you** (session timeout, or a `LeaveGroup` you did not send). Go back to `NotAMember` and join from scratch.
- **Committing offsets during `PreparingRebalance` is allowed from the *previous* generation** ("allow offset commits from previous generation"), but during `CompletingRebalance` it is not ("respond to offset commits with `REBALANCE_IN_PROGRESS`"). That asymmetry is in the state table and nowhere else.

## 9. Broker-side partition state machine
For one partition, on one broker:

```
  ┌───────────────────────────────────────────────────────────────────┐
  │ Offline           not a replica, or not in the ISR and not leader │
  └─────────────┬─────────────────────────────────────────────────────┘
                │ AlterPartition/LeaderAndIsr says "you are a follower at epoch E"
                ▼
  ┌───────────────────────────────────┐
  │ Follower                          │
  │  logEndOffset                     │  Fetch from leader with replicaBrokerId = me
  │  fetchOffset (my own next offset) │  append the leader's batches at the leader's offsets
  │  highWatermark                    │  truncate to DivergingEpoch when the leader says so
  └─────────────┬─────────────────────┘
                │ leader epoch changes and the metadata names me as leader
                ▼
  ┌───────────────────────────────────┐
  │ Leader                            │
  │  logEndOffset                     │  accept Produce, assign offsets
  │  highWatermark = min(logEndOffset │  serve Fetch (consumer and follower)
  │      over inSyncReplicaIds)       │  update the ISR on lag or recovery
  │  inSyncReplicaIds                 │  refuse requests naming an older leaderEpoch
  └─────────────┬─────────────────────┘
                │ epoch changes and the metadata names someone else
                ▼
              Follower  (or Offline)
```

Three invariants a broker must not break:

- **The high watermark is the minimum log end offset over the ISR**, and it never moves backwards except on an unclean leader election. Everything a consumer may read is below it.
- **Only an ISR member may become leader**, unless `unclean.leader.election.enable` is on — in which case a broker that was not in the ISR is allowed, and the high watermark may *decrease*.
- **A request naming a `currentLeaderEpoch` older than the broker's own is `FENCED_LEADER_EPOCH` (74); newer is `UNKNOWN_LEADER_EPOCH` (75).** Both are answered by the client refreshing metadata. A broker that ignores the field will serve a stale leader's data.

## 10. Minimal broker loop
```
# ---------- accept and frame ----------

function onConnectionAccepted(socket):
    connectionState = { socket, buffer: newBuffer(), authenticatedPrincipal: null,
                        saslSession: null, fetchSessions: {}, apiVersionRange: {} }
    while socket is open:
        requestSizeBytes = readInt32(connectionState.socket)
        if requestSizeBytes < 0 or requestSizeBytes > socketRequestMaxBytes:
            closeConnection(connectionState); return                # documented behaviour
        requestBytes = readExactly(connectionState.socket, requestSizeBytes)
        handleRequest(connectionState, cursorOver(requestBytes))

function handleRequest(connectionState, cursor):
    header = decodeRequestHeader(cursor)          # tolerant: header v1 if the version is unknown

    if not isVersionSupported(header.requestApiKey, header.requestApiVersion):
        if header.requestApiKey == API_KEY_API_VERSIONS:
            # KIP-511: answer with a v0 ApiVersionsResponse showing what we DO support,
            # and KEEP THE CONNECTION OPEN — the client retries at a lower version on it.
            send(encodeResponse(header.correlationId, 0, function(out):
                writeInt16(out, UNSUPPORTED_VERSION)
                writeArray(out, ourApiVersions, writeApiVersionEntry)))   # header v0 at every version
            return
        closeConnection(connectionState)          # all other APIs: no response, just close
        return

    if connectionState.saslSession is not authenticated and listenerRequiresSasl:
        if header.requestApiKey == API_KEY_SASL_HANDSHAKE:  handleSaslHandshake(...); return
        if header.requestApiKey == API_KEY_SASL_AUTHENTICATE: handleSaslAuthenticate(...); return
        sendErrorResponse(header, ILLEGAL_SASL_STATE); return

    handler = apiHandlerTable[header.requestApiKey]
    if handler is null: sendErrorResponse(header, UNSUPPORTED_VERSION); return
    handler(connectionState, header, cursor)      # one in-flight request per connection
```

```
# ---------- the handlers a minimal broker needs ----------

function handleApiVersions(connectionState, header, cursor):
    # version 0-2: empty body. version 3+: client software name/version. All readable or ignorable.
    reply(connectionState, header, function(out):
        writeInt16(out, NONE)
        writeArray(out, ourApiVersions, function(out, entry):
            writeInt16(out, entry.requestApiKey)
            writeInt16(out, entry.minimumSupportedVersion)
            writeInt16(out, entry.maximumSupportedVersion))
        if header.requestApiVersion >= 1: writeInt32(out, 0)      # throttleTimeMilliseconds
        # v3+ also writes the tagged feature fields; an empty tag buffer is legal
        if header.requestApiVersion >= 3: writeTagBuffer(out, [])
    , responseHeaderVersion = 0)                                   # ALWAYS header v0

function handleMetadata(connectionState, header, cursor):
    requestedTopics = read as the version dictates                  # [] means ALL at v0, null at v1+
    reply(connectionState, header, function(out):
        if header.requestApiVersion >= 3: writeInt32(out, 0)      # throttle
        writeArray(out, allBrokers, writeBrokerEntry)
        if header.requestApiVersion >= 2: writeNullableString(out, clusterId)
        if header.requestApiVersion >= 1: writeInt32(out, controllerId)
        writeArray(out, topicMetadataFor(requestedTopics), writeTopicEntry)
        if 8 <= header.requestApiVersion <= 10: writeInt32(out, 0)  # cluster authorized ops
        if header.requestApiVersion >= 13: writeInt16(out, NONE))   # top-level error code
```

```
# ---------- produce path ----------

function handleProduce(connectionState, header, cursor):
    request = decodeProduceRequest(cursor, header.requestApiVersion)
    for each (topicName, partitionIndex, recordBatchBytes) in request.partitions:
        partition = partitionStore.lookup(topicName, partitionIndex)
        if partition is null:                    answerFor(partitionIndex, UNKNOWN_TOPIC_OR_PARTITION, -1); continue
        if partition.leaderBrokerId != thisBrokerId:
                                                 answerFor(partitionIndex, NOT_LEADER_OR_FOLLOWER, -1); continue

        batches = batchListFrom(recordBatchBytes)       # whole batches, never split
        verifyEachBatch(batches)                        # CRC-32C, magic == 2, recordCount == count
        if any batch fails:                      answerFor(partitionIndex, CORRUPT_MESSAGE, -1); continue
        if length(recordBatchBytes) > maxMessageBytes:
                                                 answerFor(partitionIndex, MESSAGE_TOO_LARGE, -1); continue
        if partition.inSyncReplicaIds.length < minInsyncReplicas and request.acksMode == -1:
                                                 answerFor(partitionIndex, NOT_ENOUGH_REPLICAS, -1); continue

        for batch in batches:
            if idempotenceChecksFail(partition, request.transactionalId, batch):
                answerFor(partitionIndex, OUT_OF_ORDER_SEQUENCE_NUMBER, -1); continue
            if partition.alreadyHasSequence(batch.producerId, batch.baseSequence):
                answerFor(partitionIndex, DUPLICATE_SEQUENCE_NUMBER, existingBaseOffset); continue
            batch.baseOffset            = partition.logEndOffset
            batch.partitionLeaderEpoch  = partition.leaderEpoch
            partition.append(batch)                     # the bytes, unchanged
            recordProducerSequence(partition, batch)

        if request.acksMode == 0:
            continue                                    # NO response at all
        if request.acksMode == -1:
            awaitInSyncReplicaCopies(partition, baseOffset, request.requestTimeoutMilliseconds)
        answerFor(partitionIndex, NONE, baseOffset)

    if request.acksMode != 0:
        send(encodeResponse(header.correlationId, responseHeaderVersion, writeProduceResponse))
```

```
# ---------- fetch path ----------

function handleFetch(connectionState, header, cursor):
    request = decodeFetchRequest(cursor, header.requestApiVersion)
    if request.fetchSessionId != 0:
        session = connectionState.fetchSessions[request.fetchSessionId]
        if session is null:          sendError(FETCH_SESSION_ID_NOT_FOUND); return
        if request.fetchSessionEpoch != session.nextEpoch:
                                     sendError(INVALID_FETCH_SESSION_EPOCH); return
        session.mergeRequest(request)               # topics named replace; forgotten are dropped
    else:
        session = freshSessionFrom(request)

    bytesBudget = request.maxResponseBytes
    partitionAnswers = []
    for each (topicName, partitionIndex, fetchOffset, partitionMaxBytes) in session.partitions:   # in order
        partition = partitionStore.lookup(topicName, partitionIndex)
        if partition is null or partition.leaderBrokerId != thisBrokerId:
            partitionAnswers.append(errorPartition(partitionIndex, NOT_LEADER_OR_FOLLOWER, -1))
            continue
        if fetchOffset < partition.logStartOffset:
            partitionAnswers.append(errorPartition(partitionIndex, OFFSET_OUT_OF_RANGE, -1))
            continue
        readableLimit = (isolationLevel == 1) ? partition.lastStableOffset : partition.highWatermark
        batchBytes = partition.readWholeBatchesFrom(fetchOffset, readableLimit,
                                                    min(partitionMaxBytes, bytesBudget))
        bytesBudget = bytesBudget - length(batchBytes)
        partitionAnswers.append(answer { partitionIndex, errorCode: NONE,
                                         highWatermark: partition.highWatermark,
                                         lastStableOffset: partition.lastStableOffset,
                                         logStartOffset: partition.logStartOffset,
                                         abortedTransactionList: abortedTransactionsAt(partition, fetchOffset),
                                         recordBatchBytes: batchBytes })

    if totalBytes == 0 and elapsed < request.maxWaitMilliseconds:
        park the request and retry when new records reach the high watermark   # the long poll
    else:
        reply(connectionState, header, writeFetchResponse(partitionAnswers, session.sessionId))
```

```
# ---------- group and offset paths (the smallest thing that works) ----------

function handleJoinGroup(connectionState, header, cursor):
    request = decodeJoinGroupRequest(cursor, header.requestApiVersion)
    group = groupStore.lookupOrCreate(request.consumerGroupId)

    if request.memberId == "" and header.requestApiVersion >= 4:
        sendJoinGroupResponse(errorCode = MEMBER_ID_REQUIRED, memberId = group.suggestNewMemberId())
        return
    if request.memberId == "":
        request.memberId = group.assignNewMemberId()

    if group.state == Stable and memberMetadataUnchanged(group, request):
        sendJoinGroupResponse(errorCode = NONE, generationId = group.generationId,
                             protocolName = group.chosenProtocolName,
                             leader = group.leaderMemberId, members = [])   # fast path: no rebalance
        return

    group.transitionTo(PreparingRebalance)
    group.recordMemberProtocols(request.memberId, request.protocolCandidates)
    park the request; when every expected member has joined or rebalanceTimeoutMilliseconds passes:
        group.chosenProtocolName = firstCommonProtocol(group.allProtocolCandidates)
        group.leaderMemberId     = firstJoinedMember
        group.generationId       = group.generationId + 1
        group.transitionTo(CompletingRebalance)
        for each parked join request:
            reply with generationId, chosenProtocolName, leader,
                 and — only for the leader — the full member list with each member's metadata bytes

function handleSyncGroup(connectionState, header, cursor):
    request = decodeSyncGroupRequest(cursor, header.requestApiVersion)
    group = groupStore.lookup(request.consumerGroupId)
    if request.generationId != group.generationId: sendError(ILLEGAL_GENERATION); return
    if group.state == PreparingRebalance:          sendError(REBALANCE_IN_PROGRESS); return

    if request.assignmentList is not empty:                 # only the leader sends them
        group.assignmentByMemberId = map from request.assignmentList
        group.transitionTo(Stable)
        answer every parked SyncGroup with its own assignment bytes

function handleOffsetCommit(connectionState, header, cursor):
    request = decodeOffsetCommitRequest(cursor, header.requestApiVersion)
    group = groupStore.lookup(request.consumerGroupId)
    if request.apiVersion >= 9 and usesConsumerProtocol(group):
        validateMemberEpoch(group, request.memberId, request.generationIdOrMemberEpoch)   # FENCED/STALE
    else:
        if group.state == CompletingRebalance: sendError(REBALANCE_IN_PROGRESS); return
        if request.generationId != group.generationId: sendError(ILLEGAL_GENERATION); return
        if not group.hasMember(request.memberId):      sendError(UNKNOWN_MEMBER_ID); return

    for each (topicName, partitionIndex, committedOffset) in request.partitionsToCommit:
        offsetStore.put(request.consumerGroupId, topicName, partitionIndex, committedOffset,
                        request.committedMetadataBytes)
    answer per partition with NONE

function handleOffsetFetch(connectionState, header, cursor):
    request = decodeOffsetFetchRequest(cursor, header.requestApiVersion)
    if offsetStore.shardNotLoadedYet(request.consumerGroupId):
        sendError(COORDINATOR_LOAD_IN_PROGRESS); return            # the caller retries
    answer with the cached committed offset per requested partition   # -1 if none committed
```

**The three things a minimal broker can safely refuse:** `Fetch` sessions (answer `sessionId = 0` and never create one), `JoinGroup` v4's two-round join (implement the one-round v3 path and advertise `maxVersion = 3` for the group APIs), and every API in the "never from a client" row of [M4 §2 One flat key, one version per key](../m4-api-keys/README.md#2-one-flat-key-one-version-per-key) (answer `UNSUPPORTED_VERSION`).

## 11. Annotated byte samples
All samples below were **generated** by encoding the field lists from the message schemas in [M3 Encoding](../m3-encoding/README.md) and [M4 API keys](../m4-api-keys/README.md) with an independent encoder, and the record batch's CRC was computed with a CRC-32C implementation first validated against the standard check value `0xE3069283`. The *values* (host `broker-1`, port 9092, client id `notes-client`, topic `orders`) are illustrative; the *encodings* are exact.

**`ApiVersions` request v0 — 26 bytes, header 22, body 0**

```
00 00 00 16 00 12 00 00 00 00 00 01 00 0c 6e 6f
74 65 73 2d 63 6c 69 65 6e 74
```

| Octets | Value | Field |
|---|---|---|
| `00 00 00 16` | 22 | `requestSizeBytes` |
| `00 12` | 18 | `requestApiKey` = ApiVersions |
| `00 00` | 0 | `requestApiVersion` |
| `00 00 00 01` | 1 | `correlationId` |
| `00 0c` + 12 | `notes-client` | `clientId` |
| — | — | **body is empty at v0, v1 and v2** |

**`ApiVersions` response v0 — 26 bytes, header 4** (a fake two-entry API list: ApiVersions 0–3 and Metadata 0–12)

```
00 00 00 16 00 00 00 01 00 00 00 00 00 02 00 12
00 00 00 03 00 03 00 00 00 0c
```

| Octets | Value | Field |
|---|---|---|
| `00 00 00 16` | 22 | `responseSizeBytes` |
| `00 00 00 01` | 1 | `correlationId` |
| `00 00` | 0 | `errorCode` |
| `00 00 00 02` | 2 | `supportedApiList` count |
| `00 12 00 00 00 03` | 18, 0, 3 | ApiVersions `minimumSupportedVersion`…`maximumSupportedVersion` |
| `00 03 00 00 00 0c` | 3, 0, 12 | Metadata 0–12 |

**`ApiVersions` response v3 — the flexible-body-in-a-v0-header trap. 86 bytes, header 4**

```
00 00 00 52 00 00 00 01 00 00 02 00 12 00 00 00
03 00 00 00 00 00 04 00 17 02 11 6d 65 74 61 64
61 74 61 2e 76 65 72 73 69 6f 6e 00 02 00 03 00
01 08 00 00 00 00 00 00 00 07 02 17 02 11 6d 65
74 61 74 61 2e 76 65 72 73 69 6f 6e 00 03 00 02
00 03 01 00
```

| Octet offsets | Value | Field |
|---|---|---|
| 0–3 `00 00 00 52` | 82 | `responseSizeBytes` |
| 4–7 `00 00 00 01` | 1 | `correlationId` — **the header is 4 bytes; there is no tag buffer here at any version** |
| 8–9 `00 00` | 0 | `errorCode` |
| 10 `02` | 2 → **1** | `supportedApiList` **compact** count |
| 11–14 `00 12 00 00` | 18, 0 | one entry: `requestApiKey` 18, `minimumSupportedVersion` 0 |
| 15–16 `00 03` | 3 | `maximumSupportedVersion` |
| 17 `00` | 0 | the entry struct's empty tag buffer |
| 18–21 `00 00 00 00` | 0 | `throttleTimeMilliseconds` |
| 22 `04` | 4 | tagged-field count in the body's tag buffer |
| 23 `00`, 24 `17` | tag 0, size 23 | `SupportedFeatures` |
| 25 `02` | 2 → 1 | its compact array count |
| 26 `11` | 17 → 16 | the feature name's compact length |
| 27–42 | `metadata.version` | `Name` |
| 43–44 `00 02` | 2 | `MinVersion` |
| 45–46 `00 03` | 3 | `MaxVersion` |
| 47 `00` | 0 | the feature struct's empty tag buffer |
| 48 `01`, 49 `08` | tag 1, size 8 | `FinalizedFeaturesEpoch` |
| 50–57 `…07` | 7 | its value |
| 58 `02`, 59 `17` | tag 2, size 23 | `FinalizedFeatures` |
| 60 `02`, 61 `11`, 62–77 | 1, 17, `metadata.version` | its compact array, its one name |
| 78–79 `00 03` | 3 | `MaxVersionLevel` |
| 80–81 `00 02` | 2 | `MinVersionLevel` |
| 82 `00` | 0 | the struct's empty tag buffer |
| 83 `03`, 84 `01`, 85 `00` | tag 3, size 1, false | `ZkMigrationReady` |

**`Metadata` request v0 — 30 bytes; `response` v0 — 74 bytes** (one broker `broker-1:9092`, one topic `orders` with one partition, leader 1, ISR `[1]`)

```
request:
00 00 00 1a 00 03 00 00 00 00 00 02 00 0c 6e 6f
74 65 73 2d 63 6c 69 65 6e 74 00 00 00 00

response:
00 00 00 46 00 00 00 02 00 00 00 01 00 00 00 01
00 08 62 72 6f 6b 65 72 2d 31 00 00 23 84 00 00
00 01 00 00 00 06 6f 72 64 65 72 73 00 00 00 01
00 00 00 00 00 00 00 00 00 01 00 00 00 01 00 00
00 01 00 00 00 01 00 00 00 01
```

- **`00 00 00 00` at the end of the request is `requestedTopics` with count 0**, which at **v0** means "all topics". A v1 request sending the same four bytes means "no topics" ([M5 §3 Where is the data](../m5-conversation/README.md#3-where-is-the-data--bootstrap-and-the-metadata-request)).
- In the response, `00 00 23 84` is `brokerPort` = **9092** — `0x2384`. And the partition entry `00 00 | 00 00 00 00 | 00 00 00 01 | 00 00 00 01 00 00 00 01 | 00 00 00 01 00 00 00 01` is `errorCode` 0, `partitionIndex` 0, `leaderId` 1, `replicaBrokerIds` `[1]`, `inSyncReplicaIds` `[1]`.

**`Metadata` request v9 — the flexible version, 55 bytes, request header v2 (23)**

```
00 00 00 33 00 03 00 09 00 00 00 0d 00 0c 6e 6f
74 65 73 2d 63 6c 69 65 6e 74 00 02 00 00 00 00
00 00 00 00 00 00 00 00 00 00 00 00 07 6f 72 64
65 72 73 00 01 00 00
```

| Octets | Value | Field |
|---|---|---|
| `00 0c` + 12 | `notes-client` | `clientId` — still a **non-compact** nullable string |
| `00` | 0 | the request header's empty tag buffer (header v2) |
| `02` | 2 → 1 | `requestedTopics` compact count |
| `00`×16 | — | the topic's `topicId` = `ZERO_UUID` |
| `07 6f 72 64 65 72 73` | `orders` | `topicName` as a `COMPACT_NULLABLE_STRING` (7 = 6 + 1) |
| `00` | 0 | the topic struct's empty tag buffer |
| `01` | 1 | `allowAutoTopicCreationFlag` = **true** |
| `00` | 0 | `includeTopicAuthorizedOperationsFlag` = false |
| `00` | 0 | the body's empty tag buffer |

**`SaslHandshake` request v0 — 33 bytes**

```
00 00 00 1d 00 11 00 00 00 00 00 03 00 0c 6e 6f
74 65 73 2d 63 6c 69 65 6e 74 00 05 50 4c 41 49
4e
```

`00 11` = `requestApiKey` **17**; `00 05 50 4c 41 49 4e` = `securityMechanism` `"PLAIN"`.

**`SaslAuthenticate` request v0 — 49 bytes**, carrying the SASL/PLAIN token `\0alice\0alice-secret`

```
00 00 00 2d 00 24 00 00 00 00 00 04 00 0c 6e 6f
74 65 73 2d 63 6c 69 65 6e 74 00 00 00 13 00 61
6c 69 63 65 00 61 6c 69 63 65 2d 73 65 63 72 65
74
```

`00 24` = key **36**; `00 00 00 13` = `authenticationTokenBytes` length **19**; the 19 octets are `00` `61 6c 69 63 65` (`alice`) `00` `61 6c 69 63 65 2d 73 65 63 72 65 74` (`alice-secret`). **The leading `00` is the empty authzid and is part of the token, not a length.**

**`Fetch` request v15 as a follower — the tagged `replica_state` at tag 1. 117 bytes**

```
00 00 00 71 00 01 00 0f 00 00 00 0f 00 0c 6e 6f
74 65 73 2d 63 6c 69 65 6e 74 00 00 00 01 f4 00
00 00 01 03 20 00 00 00 00 00 00 00 ff ff ff ff
02 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
00 02 00 00 00 00 ff ff ff ff 00 00 00 00 00 00
00 00 ff ff ff ff 00 00 00 00 00 00 00 00 00 10
00 00 00 00 01 01 01 01 0c 00 00 00 02 00 00 00
00 00 00 00 05
```

| Octet offsets | Value | Field |
|---|---|---|
| 26 `00` | 0 | the **request header's** empty tag buffer — header v2 ends with one octet |
| 27–30 `00 00 01 f4` | 500 | `maxWaitMilliseconds` |
| 31–34 `00 00 00 01` | 1 | `minBytesToWaitFor` |
| 35–38 `03 20 00 00` | 52428800 | `maxResponseBytes` |
| 39 `00` | 0 | `isolationLevel` |
| 40–43 `00 00 00 00` | 0 | `fetchSessionId` |
| 44–47 `ff ff ff ff` | -1 | `fetchSessionEpoch` |
| 48 `02` | 2 → 1 | `topicsToFetch` compact count |
| 49–64 | `00`×16 | `topicId` = `ZERO_UUID` |
| 65 `02` | 2 → 1 | `partitionsToFetch` compact count |
| 66–69 `00 00 00 00` | 0 | `partitionIndex` |
| 70–73 `ff ff ff ff` | -1 | `currentLeaderEpoch` |
| 74–81 | 0 | `fetchOffset` |
| 82–85 `ff ff ff ff` | -1 | `lastFetchedEpoch` |
| 86–93 | 0 | `logStartOffset` |
| 94–97 `00 10 00 00` | 1048576 | `partitionMaxBytes` |
| 98 `00` | 0 | the partition struct's empty tag buffer |
| 99 `00` | 0 | the topic struct's empty tag buffer |
| 100 `01` | 1 → **0** | `forgottenTopicPartitions` compact count |
| 101 `01` | 1 → **0** | `consumerRackId` — a compact string of length 0, i.e. `""` |
| 102 `01` | 1 | the **body's** tag buffer: one tagged field present |
| 103 `01`, 104 `0c` | tag 1, size 12 | `replica_state` — a tagged struct |
| 105–108 `00 00 00 02` | 2 | its `replicaId` — **this is what makes it a follower, not a consumer** |
| 109–116 | 5 | its `replicaEpoch` |

That last row is the whole of KIP-903 in one line: a broker's identity in a `Fetch` v15+ is not a mandatory field but a **tagged struct**, so a client that ignores tag 1 is indistinguishable from a consumer — which is exactly the intent.

**The other verified samples** (same encoder, same conventions):

```
FindCoordinator request v1   key="orders-group" keyType=0, corr=7
  00 00 00 25 00 0a 00 01 00 00 00 07 00 0c 6e 6f 74 65 73 2d 63 6c 69 65 6e 74
  00 0c 6f 72 64 65 72 73 2d 67 72 6f 75 70 00

FindCoordinator response v1  nodeId=1 host="broker-1" port=9092
  00 00 00 1e 00 00 00 07 00 00 00 00 00 00 ff ff 00 00 00 01 00 08 62 72 6f
  6b 65 72 2d 31 00 00 23 84

JoinGroup response v5        generationId=2 leader="notes-client-1" 1 member
  00 00 00 6e 00 00 00 08 00 00 00 00 00 00 00 00 00 02 00 12 63 6f 6f 70 65
  72 61 74 69 76 65 2d 73 74 69 63 6b 79 00 0e 6e 6f 74 65 73 2d 63 6c 69 65
  6e 74 2d 31 00 0e 6e 6f 74 65 73 2d 63 6c 69 65 6e 74 2d 31 00 00 00 01 00
  0e 6e 6f 74 65 73 2d 63 6c 69 65 6e 74 2d 31 ff ff 00 00 00 12 00 00 00 00
  00 01 00 06 6f 72 64 65 72 73 ff ff ff ff
        ^^ throttleTimeMs=0  ^^ errorCode=0  ^^ generationId=2
                                 ^^ protocolName "cooperative-sticky"
                                                 ^^ leader   ^^ memberId

SyncGroup request v3         generationId=2, leader sends one assignment (18 bytes)
  00 00 00 6c 00 0e 00 03 00 00 00 09 00 0c 6e 6f 74 65 73 2d 63 6c 69 65 6e 74
  00 0c 6f 72 64 65 72 73 2d 67 72 6f 75 70 00 00 00 02 00 0e 6e 6f 74 65 73
  2d 63 6c 69 65 6e 74 2d 31 ff ff 00 00 00 01 00 0e 6e 6f 74 65 73 2d 63 6c
  69 65 6e 74 2d 31 00 00 00 1a 00 00 00 00 00 01 00 06 6f 72 64 65 72 73 00
  00 00 01 00 00 00 00 ff ff ff ff

Heartbeat request v3         generationId=2 memberId="notes-client-1"
  00 00 00 3a 00 0c 00 03 00 00 00 0a 00 0c 6e 6f 74 65 73 2d 63 6c 69 65 6e
  74 00 0c 6f 72 64 65 72 73 2d 67 72 6f 75 70 00 00 00 02 00 0e 6e 6f 74 65
  73 2d 63 6c 69 65 6e 74 2d 31 ff ff

OffsetCommit request v5      committedOffset=1 metadata=null
  00 00 00 56 00 08 00 05 00 00 00 0b 00 0c 6e 6f 74 65 73 2d 63 6c 69 65 6e
  74 00 0c 6f 72 64 65 72 73 2d 67 72 6f 75 70 00 00 00 02 00 0e 6e 6f 74 65
  73 2d 63 6c 69 65 6e 74 2d 31 00 00 00 01 00 06 6f 72 64 65 72 73 00 00 00
  01 00 00 00 00 00 00 00 00 00 00 00 01 ff ff
                                  ^^^^^^^^^^^^^ committedOffset = 1
                                               ^^ committedMetadata = null

OffsetCommit response v5     all partitions NONE
  00 00 00 1e 00 00 00 0b 00 00 00 00 00 00 00 01 00 06 6f 72 64 65 72 73 00
  00 00 01 00 00 00 00 00 00

OffsetFetch request v5
  00 00 00 38 00 09 00 05 00 00 00 0c 00 0c 6e 6f 74 65 73 2d 63 6c 69 65 6e
  74 00 0c 6f 72 64 65 72 73 2d 67 72 6f 75 70 00 00 00 01 00 06 6f 72 64 65
  72 73 00 00 00 01 00 00 00 00

OffsetFetch response v5      committedOffset=1, epoch=-1, metadata=null
  00 00 00 2e 00 00 00 0c 00 00 00 00 00 00 00 01 00 06 6f 72 64 65 72 73 00
  00 00 01 00 00 00 00 00 00 00 00 00 00 00 01 ff ff ff ff ff ff 00 00 00 00
```

**Reading these samples in a test harness.** The cheapest end-to-end validation available to you is: connect to a real broker, capture its `ApiVersions` response, and decode it field by field against [M4 §3 Agreeing on versions before anything else](../m4-api-keys/README.md#3-agreeing-on-versions-before-anything-else--apiversions) and [§11 Annotated byte samples](#11-annotated-byte-samples). If your decoder consumes the response exactly — no bytes left over — your type codec, your array codec and your header-version logic are all correct at once.

## 12. Ordered implementation checklist
1. **Big-endian reader/writer** for `int8/16/32/64`, `uint32`, `boolean`, `uuid`, `float64`. Unit-test round trips.
2. **Zig-zag varint and varlong** for both **write and read**, with the `-1 → 1`, `1 → 2` mapping asserted. Test the maximum and minimum values.
3. **Both length conventions**: `STRING`/`BYTES` (fixed, `-1` null) and `COMPACT_*` (varint, `0` null). Test empty-vs-null for each of the four.
4. **Arrays**: `ARRAY` (int32 count, `-1` null) and `COMPACT_ARRAY` (varint of count+1, `0` null). Test an empty array and a nested struct array.
5. **Tag buffers**: write in ascending tag order; read and skip unknown tags.
6. **Request header codec for v1 and v2**, with the version→header-version map read from the schema. Assert `clientId` is **not** compact.
7. **Response header codec for v0 and v1** — and hard-code `ApiVersionsResponse` to v0.
8. **CRC-32C**, validated against `crc32c("123456789") == 0xE3069283`. Then the record batch encoder and decoder, with the `length == bodySize` and `recordCount == count` self-checks. Compare against [§5 A produce trace, with annotated bytes](#5-a-produce-trace-with-annotated-bytes)'s 74 bytes.
9. **`ApiVersions` negotiation**: send v0 first, read the range, intersect, pin. Handle the `UNSUPPORTED_VERSION` body-as-v0-response case.
10. **`Metadata`** at the negotiated version, with the v0-vs-v1+ null/empty topic-list rule, and a metadata cache with an error-driven refresh.
11. **Connection pool** — one connection per broker, correlation-id matching, and a `max.in.flight` bound.
12. **`Fetch`** at the last non-flexible version you can manage (v11 is a good target: no tag buffers, no topic ids). Long poll by `maxWaitMs`, accumulate by `minBytes`, respect `maxResponseBytes` as a target.
13. **`ListOffsets`** with `-1` and `-2`, on the partition leader.
14. **`Produce`** at v3-to-v8 (non-flexible). Return the `baseOffset` per partition; treat `acksMode = 0` as fire-and-forget.
15. **`InitProducerId` + sequences**: per-partition `nextSequenceNumber`, `<= 5` in flight, treat `DUPLICATE_SEQUENCE_NUMBER` as success.
16. **Group membership**: `FindCoordinator` → `JoinGroup` (implement the v4+ two-round path, including `MEMBER_ID_REQUIRED`) → `SyncGroup` → `Heartbeat` → `LeaveGroup`. Encode and decode `ConsumerProtocolSubscription` / `ConsumerProtocolAssignment` yourself; the broker will not.
17. **`OffsetCommit` / `OffsetFetch`**, with `generationId` validation and `COORDINATOR_LOAD_IN_PROGRESS` retry.
18. **The broker's append path**: decode the batch, verify CRC-32C and `recordCount`, reject a wrong leader with `NOT_LEADER_OR_FOLLOWER`, assign `baseOffset = logEndOffset`, fill `partitionLeaderEpoch`, append the bytes unchanged.
19. **The broker's read path**: read whole batches from `fetchOffset` up to the readable limit (`highWatermark`, or `lastStableOffset` under `read_committed`), never splitting a batch, and return `highWatermark`/`logStartOffset`/`abortedTransactions`.
20. **The long poll**: park a `Fetch` whose total bytes are below `minBytesToWaitFor` until `maxWaitMs` or a new high watermark.
21. **The coordinator**: five group states with the transition guards from [M9 §6 What the coordinator does between requests](../m9-consuming/README.md#6-what-the-coordinator-does-between-requests--the-classic-group-state-machine), opaque membership metadata, offsets in a compacted internal topic.
22. **Error responses by code**, with the per-item-vs-top-level `errorCode` distinction per API and version.
23. **`SaslHandshake` + `SaslAuthenticate`** both versions, with the documented close-after-failure, and `ApiVersions` answered before authentication.
24. **`throttle_time_ms` honoured by sleeping**, and set to 0 where you do not throttle.
25. **Fuzz the decoder**: random truncations at every length, an oversized `requestSizeBytes`, a negative count, an unsupported `requestApiVersion`, a varint of 11 bytes, a tag buffer with a descending tag. Every one must produce a clean error or connection close — never a crash or a hang.

## 13. How to use this doc to build the sample implementation
A suggested order of work and file layout. Each step is independently testable, and each has a byte sample above to compare against.

| Step | Build | Test it by |
|---|---|---|
| 1 | `wireTypes` — fixed-width read/write, varint/varlong, both string conventions, both array conventions, tag buffers | round-trip every type; then hand-decode the `Produce` request v9 sample in [§5 A produce trace, with annotated bytes](#5-a-produce-trace-with-annotated-bytes) byte by byte |
| 2 | `crc32c` + `recordBatch` — `encodeRecordBatch`, `decodeRecordBatch`, `encodeRecord`, `decodeRecord` | assert `crc32c("123456789") == 0xE3069283`; then byte-compare `encodeRecordBatch` of the `k`/`hello` batch against [§5 A produce trace, with annotated bytes](#5-a-produce-trace-with-annotated-bytes)'s 74 bytes |
| 3 | `headers` — version→header-version map, request header v1/v2, response header v0/v1, the `ApiVersions` always-v0 rule | encode the `ApiVersions` v0 request from [§11 Annotated byte samples](#11-annotated-byte-samples) and `diff` it |
| 4 | `messages` — field codecs for ApiVersions, Metadata, Produce, Fetch, ListOffsets at the versions you implement | round-trip each; then decode the `Metadata` v0 response sample field by field |
| 5 | `clientBootstrap` — connect, `ApiVersions`, `Metadata`, version intersection, metadata cache | connect to a real broker; assert you decode its `ApiVersions` response with zero bytes left over |
| 6 | `clientProduce` — partition selection, batch assembly, `Produce`, offset reporting | produce to a real topic; read the record back with `kafka-console-consumer` |
| 7 | `clientFetch` — `ListOffsets`, `Fetch` with a long poll, batch walking, offset advancement from `baseOffset + lastOffsetDelta + 1` | consume from a real topic; assert you see records produced by another client, compressed or not |
| 8 | `clientGroup` — `FindCoordinator`, `JoinGroup`, `SyncGroup`, `Heartbeat`, `ConsumerProtocol` codecs, `OffsetCommit`/`OffsetFetch` | two of your consumers on one group; assert each partition is owned by exactly one of them and that a restart resumes at the committed offset |
| 9 | `brokerFrame` — accept loop, length prefix, header decode, version check, `ApiVersions` (all versions, v0 header) | point your own client at your own broker and get past `ApiVersions` and `Metadata` |
| 10 | `brokerStore` — partitions with a leader flag, an ISR, a log of raw batch bytes, `logEndOffset`, `highWatermark`, `logStartOffset` | unit-test append/read with the [§5 A produce trace, with annotated bytes](#5-a-produce-trace-with-annotated-bytes) batch as the golden vector |
| 11 | `brokerProduceFetch` — the append path and the read path, whole batches only, with the long poll | produce with your client, consume with your client, then swap: consume your broker with a stock client |
| 12 | `brokerCoordinator` — the five group states, opaque member metadata, an offsets store | run two of your consumers against your own broker through a full rebalance and a restart |

Rules of thumb:

- **Write the decoder first and print everything.** The fastest validation is to decode a real broker's `ApiVersions` and `Metadata` responses and compare field by field with [M4 §3 Agreeing on versions before anything else](../m4-api-keys/README.md#3-agreeing-on-versions-before-anything-else--apiversions) and [M5 §4 Reading the map](../m5-conversation/README.md#4-reading-the-map--the-metadata-response).
- **Never hand-compute a CRC, a varint or a `batchLength`.** Generate them, and compare against [§11 Annotated byte samples](#11-annotated-byte-samples)'s hex. Every derived number in this document was produced by an encoder, not by arithmetic on paper.
- **Carry the version with the byte layout everywhere.** A single `decodeMetadataRequest(input, version)` is a maintenance trap; the version decides whether the array is nullable, whether the strings are compact, and whether there is a tag buffer.
- **Keep the batch opaque in the broker.** Append it, replicate it, serve it — never decode it unless you are validating. That is what makes the design fast and what makes producer/consumer compatibility free.
- **Treat "no leader yet" as the normal case**, not an exception: `leaderId = -1` at startup, during an election, and after a broker dies. A client that spins instead of refreshing metadata will spin forever.
- **Make every error path produce a response with the right `errorCode` and the right header version** rather than throwing. That is what a client library expects; the only case that closes the connection is an unsupported request version (and, per [M12 §3 SASL: `SaslHandshake` and `SaslAuthenticate`](../m12-security/README.md#3-sasl-saslhandshake-and-saslauthenticate), a rejected SASL mechanism).

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty). Errors already found in this module are marked in red where they occur.
