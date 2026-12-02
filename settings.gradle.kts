rootProject.name = "turing-md-aggregator"

// Phase 0 (TRNGMD-101) modules. Later phases add md-client, md-gui-gateway, md-ops, ui ...
include(
    "md-common",
    "md-schema",
    "md-transport-api",
    "md-transport-chronicle",
    "md-adapter-api",
    "md-adapter-fix-common",
    "md-adapter-sim",
    "md-normaliser",
    "md-engine",
    "md-replay",
    "md-test-support",
    "md-bench",
)
