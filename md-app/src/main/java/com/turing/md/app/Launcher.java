package com.turing.md.app;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * One entry point for every process, so deployment is "same jar, different command":
 *
 * <pre>
 *   md-app normaliser --config config/md-aggregator.yaml
 *   md-app engine     --config config/md-aggregator.yaml --shard 0
 *   md-app adapter    --config config/md-aggregator.yaml --venue LSEG
 *   md-app gateway    --config config/md-aggregator.yaml        # browser UI + WebSocket
 *   md-app replicate  --config config/md-aggregator.yaml --role source|sink
 *   md-app devstack   --config config/md-aggregator.yaml        # sim venue + adapter + normaliser + engine
 * </pre>
 */
public final class Launcher {

    private Launcher() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || args[0].startsWith("-")) {
            usage();
            System.exit(2);
        }
        String command = args[0];
        Map<String, String> opts = options(args);
        AppConfig config = AppConfig.load(Path.of(opts.getOrDefault("config", "config/md-aggregator.yaml")));
        switch (command) {
            case "normaliser":
                new NormaliserProcess(config).run();
                break;
            case "engine":
                new EngineProcess(config, Integer.parseInt(opts.getOrDefault("shard", "0"))).run();
                break;
            case "adapter":
                String venue = opts.get("venue");
                if (venue == null) {
                    usage();
                    System.exit(2);
                }
                new AdapterProcess(config, venue, AdapterFactory.standard()).run();
                break;
            case "replicate":
                new ReplicationProcess(config, opts.getOrDefault("role", "")).run();
                break;
            case "gateway":
                new GatewayProcess(config).run();
                break;
            case "devstack":
                new DevStack(config, Long.parseLong(opts.getOrDefault("seed", "42"))).run();
                break;
            default:
                usage();
                System.exit(2);
        }
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> out = new HashMap<>();
        for (int i = 1; i < args.length; i++) {
            if (!args[i].startsWith("--") || i + 1 >= args.length) {
                throw new IllegalArgumentException("expected --option value, got " + args[i]);
            }
            out.put(args[i].substring(2), args[++i]);
        }
        return out;
    }

    private static void usage() {
        System.err.println("usage: md-app <normaliser|engine|adapter|gateway|replicate|devstack> --config <file>"
                + " [--shard n] [--venue name] [--role source|sink] [--seed n]");
    }
}
