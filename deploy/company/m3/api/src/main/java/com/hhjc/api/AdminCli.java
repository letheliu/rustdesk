package com.hhjc.api;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AdminCli {
    private static final int BCRYPT_STRENGTH = 12;
    private static final List<String> COMMANDS = List.of(
            "create-employee", "reset-password", "create-enroll-token", "revoke-enroll-tokens",
            "grant", "revoke", "list-devices");

    private AdminCli() {}

    public static int run(String[] args, InputStream in, PrintStream out) {
        int start = args.length > 0 && "admin".equals(args[0]) ? 1 : 0;
        if (args.length <= start) {
            usage(out);
            return 2;
        }
        if (!COMMANDS.contains(args[start])) {
            out.println("error: unknown command " + args[start]);
            usage(out);
            return 2;
        }
        String url = env("HHJC_DB_URL", "jdbc:postgresql://127.0.0.1:5433/hhjc");
        String user = env("HHJC_DB_USER", "hhjc");
        String password = env("HHJC_DB_PASSWORD", "");
        try {
            Class.forName("org.postgresql.Driver");
            try (Connection conn = DriverManager.getConnection(url, user, password)) {
                return run(args, in, out, conn);
            }
        } catch (Exception e) {
            out.println("error: " + e.getMessage());
            return 1;
        }
    }

    public static int run(String[] args, InputStream in, PrintStream out, Connection conn) {
        int start = args.length > 0 && "admin".equals(args[0]) ? 1 : 0;
        if (args.length <= start) {
            usage(out);
            return 2;
        }
        String command = args[start];
        Parsed parsed = parse(Arrays.copyOfRange(args, start + 1, args.length));
        try {
            return dispatch(command, parsed, in, out, conn);
        } catch (SQLException | IOException e) {
            out.println("error: " + e.getMessage());
            return 1;
        }
    }

    private static int dispatch(String command, Parsed parsed, InputStream in, PrintStream out, Connection conn)
            throws SQLException, IOException {
        switch (command) {
            case "create-employee": return createEmployee(parsed, in, out, conn);
            case "reset-password": return resetPassword(parsed, in, out, conn);
            case "create-enroll-token": return createEnrollToken(parsed, out, conn);
            case "revoke-enroll-tokens": return revokeEnrollTokens(out, conn);
            case "grant": return grantOrRevoke(parsed, out, conn, false);
            case "revoke": return grantOrRevoke(parsed, out, conn, true);
            case "list-devices": return listDevices(parsed, out, conn);
            default:
                out.println("error: unknown command " + command);
                usage(out);
                return 2;
        }
    }

    private static int createEmployee(Parsed parsed, InputStream in, PrintStream out, Connection conn)
            throws SQLException, IOException {
        String username = parsed.positional(0);
        if (username.isEmpty()) {
            out.println("error: username required");
            return 2;
        }
        String password = passwordOf(parsed, in);
        if (!Passwords.strong(password, 12)) {
            out.println("error: password needs 12+ chars with upper, lower, digit and symbol");
            return 2;
        }
        String hash = new BCryptPasswordEncoder(BCRYPT_STRENGTH).encode(password);
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO employee(username, password_hash, display_name, email, is_admin) VALUES (?,?,?,?,?)")) {
            ps.setString(1, username);
            ps.setString(2, hash);
            ps.setString(3, parsed.flag("display-name", username));
            ps.setString(4, parsed.flag("email", ""));
            ps.setBoolean(5, parsed.has("admin"));
            ps.executeUpdate();
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState())) {
                out.println("error: employee already exists: " + username);
                return 1;
            }
            throw e;
        }
        out.println("created employee " + username);
        return 0;
    }

    private static int resetPassword(Parsed parsed, InputStream in, PrintStream out, Connection conn)
            throws SQLException, IOException {
        String username = parsed.positional(0);
        if (username.isEmpty()) {
            out.println("error: username required");
            return 2;
        }
        String password = passwordOf(parsed, in);
        if (!Passwords.strong(password, 12)) {
            out.println("error: password needs 12+ chars with upper, lower, digit and symbol");
            return 2;
        }
        String hash = new BCryptPasswordEncoder(BCRYPT_STRENGTH).encode(password);
        int changed;
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE employee SET password_hash = ?, failed_attempts = 0, locked_until = NULL WHERE username = ?")) {
            ps.setString(1, hash);
            ps.setString(2, username);
            changed = ps.executeUpdate();
        }
        if (changed == 0) {
            out.println("error: no such employee: " + username);
            return 1;
        }
        out.println("password reset for " + username);
        return 0;
    }

    private static int createEnrollToken(Parsed parsed, PrintStream out, Connection conn) throws SQLException {
        String token = parsed.flag("token", "");
        if (token.isEmpty()) token = randomToken();
        if (token.length() < 24) {
            out.println("error: token needs at least 24 chars");
            return 2;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO enroll_token(token_sha256, label) VALUES (?, ?)")) {
            ps.setString(1, Hashes.sha256Hex(token));
            ps.setString(2, parsed.flag("label", ""));
            ps.executeUpdate();
        }
        out.println("token=" + token);
        return 0;
    }

    private static int revokeEnrollTokens(PrintStream out, Connection conn) throws SQLException {
        int changed;
        try (PreparedStatement ps = conn.prepareStatement("UPDATE enroll_token SET active = FALSE WHERE active")) {
            changed = ps.executeUpdate();
        }
        out.println("revoked " + changed + " enroll token(s)");
        return 0;
    }

    private static int grantOrRevoke(Parsed parsed, PrintStream out, Connection conn, boolean remove)
            throws SQLException {
        String username = parsed.positional(0);
        String rustdeskId = parsed.positional(1);
        Long employeeId = lookup(conn, "SELECT id FROM employee WHERE username = ?", username);
        if (employeeId == null) {
            out.println("error: no such employee: " + username);
            return 1;
        }
        Long deviceId = lookup(conn, "SELECT id FROM device WHERE rustdesk_id = ?", rustdeskId);
        if (deviceId == null) {
            out.println("error: no such device: " + rustdeskId);
            return 1;
        }
        String sql = remove
                ? "DELETE FROM employee_device WHERE employee_id = ? AND device_id = ?"
                : "INSERT INTO employee_device(employee_id, device_id) VALUES (?,?) ON CONFLICT DO NOTHING";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, employeeId);
            ps.setLong(2, deviceId);
            ps.executeUpdate();
        }
        out.println((remove ? "revoked " : "granted ") + username + " -> " + rustdeskId);
        return 0;
    }

    private static int listDevices(Parsed parsed, PrintStream out, Connection conn) throws SQLException {
        String username = parsed.positional(0);
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT d.rustdesk_id, d.hostname, d.platform, d.device_group
                FROM employee_device ed
                JOIN employee e ON e.id = ed.employee_id
                JOIN device d ON d.id = ed.device_id
                WHERE e.username = ?
                ORDER BY d.id
                """)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                int count = 0;
                while (rs.next()) {
                    count++;
                    out.println("id=" + rs.getString(1) + " hostname=" + rs.getString(2)
                            + " platform=" + rs.getString(3) + " group=" + rs.getString(4));
                }
                if (count == 0) out.println("(no devices)");
            }
        }
        return 0;
    }

    private static Long lookup(Connection conn, String sql, String value) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, value);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : null;
            }
        }
    }

    private static String passwordOf(Parsed parsed, InputStream in) throws IOException {
        String password = parsed.flag("password", "");
        if (!password.isEmpty()) return password;
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line = reader.readLine();
        return line == null ? "" : line;
    }

    private static String randomToken() {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private static Parsed parse(String[] args) {
        Parsed parsed = new Parsed();
        int i = 0;
        while (i < args.length) {
            String arg = args[i];
            if (arg.startsWith("--")) {
                boolean hasValue = i + 1 < args.length && !args[i + 1].startsWith("--");
                parsed.flags.put(arg.substring(2), hasValue ? args[i + 1] : "true");
                if (hasValue) i++;
            } else {
                parsed.positional.add(arg);
            }
            i++;
        }
        return parsed;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isEmpty() ? fallback : value;
    }

    private static void usage(PrintStream out) {
        out.println("usage: hhjc-api admin <command>");
        out.println("  create-employee <username> [--password <pw>] [--display-name <name>] [--email <email>] [--admin]");
        out.println("  reset-password <username> [--password <pw>]");
        out.println("  create-enroll-token [--label <label>] [--token <token>]");
        out.println("  revoke-enroll-tokens");
        out.println("  grant <username> <rustdesk-id>");
        out.println("  revoke <username> <rustdesk-id>");
        out.println("  list-devices <username>");
    }

    private static final class Parsed {
        final Map<String, String> flags = new LinkedHashMap<>();
        final List<String> positional = new ArrayList<>();

        String positional(int index) {
            return index < positional.size() ? positional.get(index) : "";
        }

        String flag(String name, String fallback) {
            return flags.getOrDefault(name, fallback);
        }

        boolean has(String name) {
            return flags.containsKey(name);
        }
    }
}
