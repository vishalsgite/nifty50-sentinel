# Private synthetic forecast serving

The default-disabled Spring Boot profile exposes an authenticated loopback API backed by Sentinel PostgreSQL. Each Java dispatcher owns one warm Python child with a bounded line protocol. The child reads a checksummed installation catalog and preloads JSON model fits and qualified fixture cuts into private memory. Java validates and persists the returned result. PostgreSQL supplies the queue, request identity and publication boundary.

The process per dispatcher provides a deadline and a restart boundary without introducing a network service or copying NumPy mathematics into Java. A per-request interpreter would add startup and reload costs. A separate HTTP server would add network and deployment dependencies. Kafka and Service 3 integration belong to SNT-10B.

The Python installation uses the corrected SNT-09B-R registration and the existing empirical laws. It reconstructs conditional marginals, direct index alternatives, the aligned and shuffled constituent mixture and the frozen hybrid. No model fitting or selection occurs at runtime. Each Java request binds the protocol, catalog cut, artifact digest and exact horizon. Python resolves them from its immutable inventory. Child process stdout carries protocol frames. Input and output limits are 4 KiB and 2 MiB, respectively. The child receives a reduced environment and has no database or API bearer.

Local Maven and Python runtime versions are recorded with the qualification. This phase packages the Java orchestration as the Sentinel boot jar and loads Python from an installer-supplied, verified source directory and interpreter. The qualification uses a local Windows process boundary and a separate PostgreSQL container.
