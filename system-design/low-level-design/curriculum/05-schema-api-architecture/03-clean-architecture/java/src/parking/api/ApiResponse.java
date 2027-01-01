package parking.api;

/** What a controller returns: an HTTP-style status plus a body. No web framework needed to test it. */
public record ApiResponse<T>(int status, T body) {}
