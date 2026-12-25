/*
 * raven_core.h - stable C ABI over raven-core for iOS, desktop and C/C++ hosts.
 *
 * Ownership: every function that returns data through an out_ptr/out_len pair
 * transfers ownership to the caller. Release the buffer with raven_bytes_free
 * using the exact length that was reported. An empty buffer is reported as
 * (NULL, 0), and raven_bytes_free(NULL, 0) is a safe no-op.
 */
#ifndef RAVEN_CORE_H
#define RAVEN_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Status codes returned by functions that report an int32_t status. */
#define RAVEN_OK 0
#define RAVEN_EMPTY 1
#define RAVEN_INVALID_ARG (-1)
#define RAVEN_PANIC (-2)

/* Returns the ABI version implemented by this library (currently 1). */
uint32_t raven_abi_version(void);

/* Releases a buffer returned through an out_ptr/out_len pair. */
void raven_bytes_free(uint8_t *ptr, size_t len);

/*
 * Runs one numbered operation (historical V1 tuple) and writes the encoded
 * result to *out_ptr / *out_len.
 */
int32_t raven_run_op(int32_t kind,
                     const uint8_t *input_ptr,
                     size_t input_len,
                     int64_t argument,
                     int32_t limit,
                     uint8_t ascending,
                     uint8_t **out_ptr,
                     size_t *out_len);

/*
 * Runs one V2 request frame and writes the encoded result frame to
 * *out_ptr / *out_len. Malformed frames still produce a ProtocolError frame.
 */
int32_t raven_dispatch_v2(const uint8_t *frame_ptr,
                          size_t frame_len,
                          uint8_t **out_ptr,
                          size_t *out_len);

/* Cancels one in-flight V2 request and writes its encoded result frame. */
int32_t raven_cancel_v2(int64_t request_id,
                        uint8_t **out_ptr,
                        size_t *out_len);

/*
 * Opens one streaming V2 HTTP/HTTPS transport.
 * Returns a positive stream handle on success, or 0 on failure, invalid
 * arguments or panic.
 */
int64_t raven_http_open_v2(const uint8_t *packet_ptr,
                           size_t packet_len,
                           const uint8_t *roots_ptr,
                           size_t roots_len,
                           const uint8_t *body_ptr,
                           size_t body_len);

/* Pulls the next encoded event from one V2 stream. */
int32_t raven_http_next_v2(int64_t handle,
                           int32_t wait_ms,
                           uint8_t **out_ptr,
                           size_t *out_len);

/* Releases one V2 stream handle. Non-positive handles are ignored. */
void raven_http_close_v2(int64_t handle);

/* Advances transport generations and evicts idle clients. */
void raven_http_evict_v2(void);

#ifdef __cplusplus
}
#endif

#endif /* RAVEN_CORE_H */
