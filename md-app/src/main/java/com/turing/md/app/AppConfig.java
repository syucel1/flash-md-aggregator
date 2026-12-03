package com.turing.md.app;

import com.turing.md.common.config.ConfigNode;
import com.turing.md.common.config.SimpleYaml;
import com.turing.md.common.config.SourcesConfig;
import com.turing.md.transport.idle.IdleStrategy;

import java.nio.file.Path;

/** Process level settings plus the shared venue/source registries. */
public final class AppConfig {

    private final Path file;
    private final ConfigNode root;
    private final SourcesConfig sources;

    private AppConfig(Path file, ConfigNode root) {
        this.file = file;
        this.root = root;
        this.sources = SourcesConfig.from(root);
    }

    public static AppConfig load(Path file) {
        return new AppConfig(file, SimpleYaml.load(file));
    }

    public Path file() {
        return file;
    }

    public ConfigNode root() {
        return root;
    }

    public SourcesConfig sources() {
        return sources;
    }

    public Path queues() {
        return Path.of(root.get("queues").asString("queues"));
    }

    /** busy (pinned cores, prod), yield (shared box), backoff (dev laptops). */
    public IdleStrategy idle() {
        String s = root.get("idle").asString("backoff");
        switch (s) {
            case "busy":
                return IdleStrategy.busySpin();
            case "yield":
                return IdleStrategy.yielding();
            case "backoff":
                return IdleStrategy.backoff();
            default:
                throw new IllegalArgumentException("idle: expected busy|yield|backoff, got " + s);
        }
    }

    public long statsIntervalMillis() {
        return root.get("statsIntervalMs").asLong(10_000);
    }
}
