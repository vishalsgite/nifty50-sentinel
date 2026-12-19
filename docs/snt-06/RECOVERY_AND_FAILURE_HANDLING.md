# Recovery and failure handling

The isolated client applies a bounded request deadline, size limit, local permit count and exact request coordinates. It returns typed states for malformed replies, authorization, throttling, unavailable transport, deadlines and interrupts. A valid Retry-After header is returned as a not-before instant for the fixture caller. The client makes one attempt per explicit invocation and owns its HTTP connections until closed.

Recovery currently consists of a new explicit retrieval with a new attempt identity. There is no GMIE persistence, durable acknowledgement, background retry, token refresh, revocation queue or worker fence. Package restart, database interruption and late correction propagation for intelligence require the integrated lifecycle.
