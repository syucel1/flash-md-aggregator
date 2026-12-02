rootProject.name = "turing-md-aggregator"

// Phase 0 (TRNGMD-101), phase 1 (TRNGMD-102) and phase 2 (TRNGMD-103) modules. Later phases add md-ops ...
include(
    "md-common",
    "md-schema",
    "md-transport-api",
    "md-transport-chronicle",
    "md-adapter-api",
    "md-adapter-fix-common",
    "md-adapter-sim",
    "md-adapter-lseg",
    "md-adapter-360t",
    "md-normaliser",
    "md-engine",
    "md-replay",
    "md-gateway",
    "md-client",
    "md-replication",
    "md-app",
    "md-test-support",
    "md-bench",
)
