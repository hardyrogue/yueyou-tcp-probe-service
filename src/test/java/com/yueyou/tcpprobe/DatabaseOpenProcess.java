package com.yueyou.tcpprobe;

import java.sql.DriverManager;
import java.sql.SQLException;

/** Separate JVM fixture: code 7 means H2 correctly refused an already-open database. */
public class DatabaseOpenProcess {
    public static void main(String[] args) throws Exception {
        try (var ignored = DriverManager.getConnection(args[0], "sa", "")) {
            System.exit(0);
        } catch (SQLException ex) {
            System.exit(ex.getErrorCode() == 90020 ? 7 : 9);
        }
    }
}
