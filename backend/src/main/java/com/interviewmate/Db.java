
package com.interviewmate;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

final class Db {

    static long insert(JdbcTemplate db, String sql, Object... args) {
        var kh = new GeneratedKeyHolder();

        db.update(con -> {
            var ps = con.prepareStatement(sql, new String[]{"ID"});

            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }

            return ps;
        }, kh);

        Number key = kh.getKey();

        if (key == null) {
            throw new IllegalStateException("Failed to retrieve generated ID");
        }

        return key.longValue();
    }
}
