package dev.handoff.sim;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** {@code compare} tests matching policies in simulated time. {@code live} drives running servers. */
public final class Main {

    private static final String USAGE = """
            Usage:
              compare [--shifts 200]
              live    [--servers http://localhost:8080] [--couriers 60] [--orders-per-minute 40]
                      [--seconds 60] [--heartbeat-ms 500] [--speed 20] [--decline 0.1] [--seed 1]
            """;

    private Main() {
    }

    public static void main(String[] args) throws InterruptedException {
        if (args.length == 0 || args.length % 2 == 0) {
            System.err.print(USAGE);
            System.exit(2);
        }
        Map<String, String> options = new HashMap<>();
        for (int i = 1; i < args.length; i += 2) {
            options.put(args[i], args[i + 1]);
        }
        switch (args[0]) {
            case "compare" -> Compare.run(Integer.parseInt(options.getOrDefault("--shifts", "200")));
            case "live" -> {
                boolean clean = new Live(new Live.Options(
                        List.of(options.getOrDefault("--servers", "http://localhost:8080").split(",")),
                        Integer.parseInt(options.getOrDefault("--couriers", "60")),
                        Double.parseDouble(options.getOrDefault("--orders-per-minute", "40")),
                        Duration.ofSeconds(Long.parseLong(options.getOrDefault("--seconds", "60"))),
                        Duration.ofMillis(Long.parseLong(options.getOrDefault("--heartbeat-ms", "500"))),
                        Double.parseDouble(options.getOrDefault("--speed", "20")),
                        Double.parseDouble(options.getOrDefault("--decline", "0.1")),
                        Long.parseLong(options.getOrDefault("--seed", "1")))).run();
                System.exit(clean ? 0 : 1);
            }
            default -> {
                System.err.print(USAGE);
                System.exit(2);
            }
        }
    }
}
