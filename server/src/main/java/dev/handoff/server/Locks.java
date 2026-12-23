package dev.handoff.server;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Locks shared by all servers. Postgres releases them when the transaction ends, including when the
 * server holding one dies, so no lease or timeout is needed.
 */
final class Locks {

    static final long DISPATCH = 1;
    static final long RELAY = 2;

    private Locks() {
    }

    static boolean tryLock(JdbcTemplate jdbc, long key) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("select pg_try_advisory_xact_lock(?)", Boolean.class, key));
    }
}
