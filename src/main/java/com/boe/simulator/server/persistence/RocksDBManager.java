package com.boe.simulator.server.persistence;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.rocksdb.ColumnFamilyDescriptor;
import org.rocksdb.ColumnFamilyHandle;
import org.rocksdb.ColumnFamilyOptions;
import org.rocksdb.DBOptions;
import org.rocksdb.Options;
import org.rocksdb.RocksDB;
import org.rocksdb.RocksDBException;
import org.rocksdb.RocksIterator;
import org.rocksdb.WriteBatch;
import org.rocksdb.WriteOptions;

public class RocksDBManager {
    private static final Logger LOGGER = Logger.getLogger(RocksDBManager.class.getName());
    private static RocksDBManager instance;

    private final String dbPath;
    private RocksDB db;
    private final Map<String, ColumnFamilyHandle> columnFamilyHandles;

    // Column Family names
    public static final String CF_DEFAULT = "default";
    public static final String CF_USERS = "users";
    public static final String CF_SESSIONS = "sessions";
    public static final String CF_CONFIG = "config";
    public static final String CF_ORDERS = "orders";
    public static final String CF_TRADES = "trades";
    private static final Set<String> COLUMN_FAMILIES = Set.of(CF_USERS, CF_SESSIONS, CF_CONFIG, CF_ORDERS, CF_TRADES);

    private RocksDBManager(String dbPath) {
        this.dbPath = dbPath;
        this.columnFamilyHandles = new ConcurrentHashMap<>();
    }

    public static synchronized RocksDBManager getInstance(String dbPath) {
        if (instance == null) {
            instance = new RocksDBManager(dbPath);
            instance.initialize();
        }
        return instance;
    }

    public static RocksDBManager getInstance() {
        return getInstance("./data/rocksdb");
    }

    private void initialize() {
        try {
            // Load RocksDB native library
            RocksDB.loadLibrary();

            // Create directory if not exists
            Path path = Paths.get(dbPath);
            if (!Files.exists(path)) {
                Files.createDirectories(path);
                LOGGER.log(Level.INFO, "Created RocksDB directory: {0}", dbPath);
            }

            try (Options options = new Options()
                    .setCreateIfMissing(true)
                    .setCreateMissingColumnFamilies(true)) {

                Set<String> existing = new HashSet<>();
                try {
                    for (byte[] name : RocksDB.listColumnFamilies(options, dbPath)) {
                        existing.add(new String(name, StandardCharsets.UTF_8));
                    }
                } catch (RocksDBException e) {
                    LOGGER.info("No existing column families found, will create new DB");
                }

                Set<String> toOpen = new LinkedHashSet<>(COLUMN_FAMILIES);
                toOpen.addAll(existing);
                toOpen.remove(CF_DEFAULT);

                List<ColumnFamilyDescriptor> columnFamilyDescriptors = new ArrayList<>();
                columnFamilyDescriptors.add(new ColumnFamilyDescriptor(RocksDB.DEFAULT_COLUMN_FAMILY, new ColumnFamilyOptions()));
                for (String cfName : toOpen) {
                    columnFamilyDescriptors.add(new ColumnFamilyDescriptor(
                            cfName.getBytes(StandardCharsets.UTF_8), new ColumnFamilyOptions()));
                }

                List<ColumnFamilyHandle> handles = new ArrayList<>();
                try (DBOptions dbOptions = new DBOptions()
                        .setCreateIfMissing(true)
                        .setCreateMissingColumnFamilies(true)) {
                    db = RocksDB.open(dbOptions, dbPath, columnFamilyDescriptors, handles);
                }

                for (int i = 0; i < columnFamilyDescriptors.size(); i++) {
                    String cfName = new String(columnFamilyDescriptors.get(i).getName(), StandardCharsets.UTF_8);
                    ColumnFamilyHandle handle = handles.get(i);
                    if (cfName.equals(CF_DEFAULT) || COLUMN_FAMILIES.contains(cfName)) {
                        columnFamilyHandles.put(cfName, handle);
                    } else {
                        db.dropColumnFamily(handle);
                        handle.close();
                        LOGGER.log(Level.INFO, "Dropped unused column family: {0}", cfName);
                    }
                }

                LOGGER.log(Level.INFO, "RocksDB initialized successfully at: {0}", dbPath);
                LOGGER.log(Level.INFO, "Column families: {0}", columnFamilyHandles.keySet());
            }
        } catch (IOException | RocksDBException | UnsatisfiedLinkError e) {
            LOGGER.log(Level.SEVERE, "Failed to initialize RocksDB", e);
            throw new RuntimeException("Failed to initialize RocksDB", e);
        }
    }

    public void put(String columnFamily, byte[] key, byte[] value) throws RocksDBException {
        ColumnFamilyHandle handle = getColumnFamilyHandle(columnFamily);
        db.put(handle, key, value);
    }

    public byte[] get(String columnFamily, byte[] key) throws RocksDBException {
        ColumnFamilyHandle handle = getColumnFamilyHandle(columnFamily);
        return db.get(handle, key);
    }

    public void delete(String columnFamily, byte[] key) throws RocksDBException {
        ColumnFamilyHandle handle = getColumnFamilyHandle(columnFamily);
        db.delete(handle, key);
    }

    public boolean exists(String columnFamily, byte[] key) throws RocksDBException {
        byte[] value = get(columnFamily, key);
        return value != null;
    }

    public List<byte[]> getKeysWithPrefix(String columnFamily, byte[] prefix) throws RocksDBException {
        List<byte[]> keys = new ArrayList<>();
        ColumnFamilyHandle handle = getColumnFamilyHandle(columnFamily);

        try (RocksIterator iterator = db.newIterator(handle)) {
            iterator.seek(prefix);
            while (iterator.isValid()) {
                byte[] key = iterator.key();
                // Check if key starts with prefix
                if (startsWith(key, prefix)) {
                    keys.add(key);
                    iterator.next();
                } else {
                    break;
                }
            }
        }
        return keys;
    }

    public Map<byte[], byte[]> getAll(String columnFamily) throws RocksDBException {
        Map<byte[], byte[]> result = new HashMap<>();
        ColumnFamilyHandle handle = getColumnFamilyHandle(columnFamily);

        try (RocksIterator iterator = db.newIterator(handle)) {
            iterator.seekToFirst();
            while (iterator.isValid()) {
                result.put(iterator.key(), iterator.value());
                iterator.next();
            }
        }
        return result;
    }

    public void writeBatch(WriteBatchOperation... operations) throws RocksDBException {
        try (WriteBatch batch = new WriteBatch();
             WriteOptions writeOptions = new WriteOptions()) {

            for (WriteBatchOperation op : operations) {
                ColumnFamilyHandle handle = getColumnFamilyHandle(op.columnFamily());
                switch (op.type()) {
                    case PUT -> batch.put(handle, op.key(), op.value());
                    case DELETE -> batch.delete(handle, op.key());
                }
            }
            db.write(writeOptions, batch);
        }
    }

    private ColumnFamilyHandle getColumnFamilyHandle(String columnFamily) {
        ColumnFamilyHandle handle = columnFamilyHandles.get(columnFamily);
        if (handle == null) throw new IllegalArgumentException("Unknown column family: " + columnFamily);

        return handle;
    }

    private boolean startsWith(byte[] array, byte[] prefix) {
        if (array.length < prefix.length) return false;

        for (int i = 0; i < prefix.length; i++) {
            if (array[i] != prefix[i]) return false;
        }
        return true;
    }

    public synchronized void close() {
        if (db != null) {

            for (ColumnFamilyHandle handle : columnFamilyHandles.values()) {
                handle.close();
            }
            columnFamilyHandles.clear();

            // Close DB
            db.close();
            db = null;
            LOGGER.info("RocksDB closed successfully");
        }
    }

    public synchronized void clearColumnFamily(String cfName) throws RocksDBException {
        ColumnFamilyHandle handle = getColumnFamilyHandle(cfName);
        List<byte[]> keys = new ArrayList<>();
        try (RocksIterator it = db.newIterator(handle)) {
            it.seekToFirst();
            while (it.isValid()) {
                keys.add(it.key().clone());
                it.next();
            }
        }
        try (WriteBatch batch = new WriteBatch();
             WriteOptions opts = new WriteOptions()) {
            for (byte[] key : keys) {
                batch.delete(handle, key);
            }
            db.write(opts, batch);
        }
        LOGGER.log(Level.INFO, "Cleared {0} keys from column family: {1}", new Object[]{keys.size(), cfName});
    }

    public String getDbPath() {
        return dbPath;
    }

    public boolean isOpen() {
        return db != null;
    }

    public boolean isClosed() {
        return db == null;
    }

    // Nested record for batch operations
    public record WriteBatchOperation(
            OperationType type,
            String columnFamily,
            byte[] key,
            byte[] value
    ) {
        public WriteBatchOperation(OperationType type, String columnFamily, byte[] key) {
            this(type, columnFamily, key, null);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof WriteBatchOperation(OperationType otherType, String otherColumnFamily, byte[] otherKey, byte[] otherValue)
                    && type == otherType
                    && java.util.Objects.equals(columnFamily, otherColumnFamily)
                    && java.util.Arrays.equals(key, otherKey) && java.util.Arrays.equals(value, otherValue);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * java.util.Objects.hash(type, columnFamily) + java.util.Arrays.hashCode(key)) + java.util.Arrays.hashCode(value);
        }

        @Override
        public String toString() {
            return "WriteBatchOperation[type=" + type + ", columnFamily=" + columnFamily
                    + ", key=" + java.util.Arrays.toString(key) + ", value=" + java.util.Arrays.toString(value) + "]";
        }
    }

    public enum OperationType {
        PUT, DELETE
    }
}
