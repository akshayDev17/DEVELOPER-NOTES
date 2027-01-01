# File Transfer (FTP, SFTP)

🔙 [Back to Developer Tools](README.md)

## FTP (File Transfer Protocol)

- An **application-layer** protocol to move files between hosts over **TCP**.
- Client-server.
- **Two connections:** control and data, so two ports.
  - Why: the designers feared heavy data traffic would delay control commands.

  <img src="images/ftp.png"/>

- **A session**
  - The client opens a control connection to server port **21**.
  - User name and password go over it.
  - So do commands such as changing the remote directory.
  - For each file, a data connection is opened, carries **exactly one file**, and closes.
    - **Active mode:** the server opens it from port **20**.
    - **Passive mode:** the client opens it to a port the server names.
  - The control connection stays open for the whole session; data connections do not persist.
- Firewalls and NAT came much later.
- [Video walkthrough](https://www.youtube.com/watch?v=U0LzX_tTiNw)
- **Not secure**
  - Passwords and file data travel in plain text, so FTP is open to eavesdropping.
- **Using it**
  - From a browser or an FTP client: type the server's address.
  - A popular free client: FileZilla.

## SFTP (SSH File Transfer Protocol)

- Adopted to replace FTP with secure transfer.
- Has the security and authentication of SSH.
  - It runs inside an **SSH session**, which protects the connection.
- **One channel** carries both commands and data, unlike FTP.
- Public-key cryptography verifies the server.
  - The client proves itself with a key or a password.

## SFTP steps

1. The client asks to connect.
2. The server replies with a welcome giving its highest SSH version.
3. The client sends its own highest SSH version.
4. The server sends its supported algorithms and some random data (a cookie).
5. The client does the same.
6. The client starts key exchange, using an algorithm **both support**, and sends its parameters.
7. The server replies with its parameters and its public key.
8. The server hashes everything exchanged so far, signs the hash with its private key, and sends the signature.
9. The client computes the same hash and checks the signature with the server's public key.
   - No match → the connection is dropped.
10. The connection is now encrypted, with keys derived from the agreed algorithms and parameters.
11. The client sends a user ID and password (or proves its key); the server grants or refuses access.
12. The client asks for the SFTP subsystem; the server reports success or failure.
13. Both sides exchange their SFTP version.
14. The client sends file operation requests.
    - The server checks permissions, then returns success or failure.

## Disadvantages of SFTP

- The protocol is binary, so the raw traffic is not human-readable for logging.
- SSH keys are hard to manage and validate.
- The standards leave some things optional or recommended, so different vendors' software may not be compatible.
