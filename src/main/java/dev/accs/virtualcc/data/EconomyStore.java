package dev.accs.virtualcc.data;

import java.nio.file.Path;
import java.sql.*;
import java.util.*;

/** SQLite-backed authoritative balances and dimension-qualified ATM locations. */
public final class EconomyStore implements AutoCloseable {
    private final Connection connection;

    public EconomyStore(Path path) throws SQLException {
        connection = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath());
        try (Statement s = connection.createStatement()) {
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("PRAGMA synchronous=FULL");
            s.execute("PRAGMA foreign_keys=ON");
            s.execute("CREATE TABLE IF NOT EXISTS balances (uuid TEXT PRIMARY KEY NOT NULL, balance INTEGER NOT NULL CHECK(balance >= 0))");
            s.execute("CREATE TABLE IF NOT EXISTS atms (dimension TEXT NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL, block_id TEXT NOT NULL DEFAULT '', PRIMARY KEY(dimension,x,y,z))");
            boolean hasBlockId = false;
            try (ResultSet columns = s.executeQuery("PRAGMA table_info(atms)")) { while (columns.next()) if ("block_id".equalsIgnoreCase(columns.getString("name"))) hasBlockId = true; }
            if (!hasBlockId) s.execute("ALTER TABLE atms ADD COLUMN block_id TEXT NOT NULL DEFAULT ''");
            s.execute("CREATE TABLE IF NOT EXISTS transactions (id TEXT PRIMARY KEY NOT NULL, uuid TEXT NOT NULL, delta INTEGER NOT NULL, balance_after INTEGER NOT NULL, kind TEXT NOT NULL, created_at INTEGER NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS keep_inventory_preferences (uuid TEXT PRIMARY KEY NOT NULL, enabled INTEGER NOT NULL CHECK(enabled IN (0,1)))");
        }
    }

    public synchronized long balance(UUID id) throws SQLException {
        try (PreparedStatement q = connection.prepareStatement("SELECT balance FROM balances WHERE uuid=?")) {
            q.setString(1, id.toString());
            try (ResultSet r = q.executeQuery()) { return r.next() ? r.getLong(1) : 0L; }
        }
    }

    public synchronized Optional<Boolean> keepInventoryOverride(UUID id) throws SQLException {
        try (PreparedStatement q = connection.prepareStatement("SELECT enabled FROM keep_inventory_preferences WHERE uuid=?")) {
            q.setString(1, id.toString());
            try (ResultSet r = q.executeQuery()) { return r.next() ? Optional.of(r.getInt(1) != 0) : Optional.empty(); }
        }
    }

    public synchronized void setKeepInventoryOverride(UUID id, boolean enabled) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("INSERT INTO keep_inventory_preferences(uuid,enabled) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET enabled=excluded.enabled")) {
            p.setString(1, id.toString()); p.setInt(2, enabled ? 1 : 0); p.executeUpdate();
        }
    }

    public synchronized Result change(UUID id, long delta, String kind) throws SQLException {
        if (delta == 0) return new Result(false, balance(id), "zero");
        if (delta == Long.MIN_VALUE) return new Result(false, balance(id), "overflow");
        connection.setAutoCommit(false);
        try {
            long before = balance(id);
            if (delta < 0 && before < -delta) { connection.rollback(); return new Result(false, before, "insufficient"); }
            if (delta > 0 && before > Long.MAX_VALUE - delta) { connection.rollback(); return new Result(false, before, "overflow"); }
            long after = before + delta;
            try (PreparedStatement p = connection.prepareStatement("INSERT INTO balances(uuid,balance) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET balance=excluded.balance")) {
                p.setString(1, id.toString()); p.setLong(2, after); p.executeUpdate();
            }
            try (PreparedStatement p = connection.prepareStatement("INSERT INTO transactions(id,uuid,delta,balance_after,kind,created_at) VALUES(?,?,?,?,?,?)")) {
                p.setString(1, UUID.randomUUID().toString()); p.setString(2, id.toString()); p.setLong(3, delta); p.setLong(4, after); p.setString(5, kind); p.setLong(6, System.currentTimeMillis()); p.executeUpdate();
            }
            connection.commit(); return new Result(true, after, "ok");
        } catch (SQLException | RuntimeException e) { connection.rollback(); throw e; }
        finally { connection.setAutoCommit(true); }
    }

    public synchronized Result set(UUID id, long amount) throws SQLException {
        if (amount < 0) return new Result(false, balance(id), "negative");
        long before = balance(id);
        if (amount == before) return new Result(false, before, "unchanged");
        connection.setAutoCommit(false);
        try {
            try (PreparedStatement p = connection.prepareStatement("INSERT INTO balances(uuid,balance) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET balance=excluded.balance")) {
                p.setString(1, id.toString()); p.setLong(2, amount); p.executeUpdate();
            }
            try (PreparedStatement p = connection.prepareStatement("INSERT INTO transactions(id,uuid,delta,balance_after,kind,created_at) VALUES(?,?,?,?,?,?)")) {
                p.setString(1, UUID.randomUUID().toString()); p.setString(2, id.toString()); p.setLong(3, amount - before); p.setLong(4, amount); p.setString(5, "admin_set"); p.setLong(6, System.currentTimeMillis()); p.executeUpdate();
            }
            connection.commit(); return new Result(true, amount, "ok");
        } catch (SQLException | RuntimeException e) { connection.rollback(); throw e; }
        finally { connection.setAutoCommit(true); }
    }

    public synchronized boolean addAtm(String dimension, int x, int y, int z, String blockId) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("INSERT OR IGNORE INTO atms(dimension,x,y,z,block_id) VALUES(?,?,?,?,?)")) {
            p.setString(1, dimension); p.setInt(2, x); p.setInt(3, y); p.setInt(4, z); p.setString(5,blockId); return p.executeUpdate() == 1;
        }
    }
    public synchronized boolean removeAtm(String dimension, int x, int y, int z) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("DELETE FROM atms WHERE dimension=? AND x=? AND y=? AND z=?")) {
            p.setString(1, dimension); p.setInt(2, x); p.setInt(3, y); p.setInt(4, z); return p.executeUpdate() == 1;
        }
    }
    public synchronized boolean isAtm(String dimension, int x, int y, int z) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("SELECT 1 FROM atms WHERE dimension=? AND x=? AND y=? AND z=?")) {
            p.setString(1, dimension); p.setInt(2, x); p.setInt(3, y); p.setInt(4, z); try (ResultSet r = p.executeQuery()) { return r.next(); }
        }
    }
    public synchronized boolean isAtm(String dimension, int x, int y, int z, String blockId) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("SELECT block_id FROM atms WHERE dimension=? AND x=? AND y=? AND z=?")) {
            p.setString(1, dimension); p.setInt(2, x); p.setInt(3, y); p.setInt(4, z); try (ResultSet r = p.executeQuery()) { return r.next() && blockId.equals(r.getString(1)); }
        }
    }
    public synchronized List<Atm> atms() throws SQLException {
        List<Atm> out = new ArrayList<>();
        try (Statement s = connection.createStatement(); ResultSet r = s.executeQuery("SELECT dimension,x,y,z,block_id FROM atms ORDER BY dimension,x,y,z")) {
            while (r.next()) out.add(new Atm(r.getString(1),r.getInt(2),r.getInt(3),r.getInt(4),r.getString(5)));
        }
        return out;
    }
    @Override public synchronized void close() throws SQLException { connection.close(); }
    public record Result(boolean success, long balance, String reason) { }
    public record Atm(String dimension, int x, int y, int z, String blockId) { }
}
