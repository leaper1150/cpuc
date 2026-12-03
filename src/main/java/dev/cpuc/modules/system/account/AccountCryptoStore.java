package dev.cpuc.modules.system.account;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure-Java AES-256-GCM authenticated encryption store persisting saved accounts at
 * {@code <configDir>/accounts.enc}.
 *
 * <p>Binary format:
 * <pre>
 *   [8 bytes]  Magic header "CPUCENC1"
 *   [16 bytes] Random per-save PBKDF2 salt
 *   [12 bytes] Random per-save 96-bit GCM IV
 *   [N bytes]  AES-256-GCM ciphertext + 128-bit authentication tag (with header as AAD)
 * </pre>
 * Plaintext Microsoft tokens are never written to disk.
 */
public final class AccountCryptoStore {
    private static final byte[] MAGIC = "CPUCENC1".getBytes(StandardCharsets.US_ASCII);
    private static final int SALT_LEN = 16;
    private static final int IV_LEN = 12;
    private static final int HEADER_LEN = MAGIC.length + SALT_LEN + IV_LEN;
    private static final int GCM_TAG_BITS = 128;
    private static final int KEY_BITS = 256;
    private static final int PBKDF2_ITERATIONS = 120_000;
    private static final String DOMAIN_SEPARATOR = "CPUC::AccountCryptoStore::AES256GCM::v1";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private final Path storePath;
    private final char[] keyPassphrase;
    private final SecureRandom secureRandom = new SecureRandom();

    public AccountCryptoStore(Path storePath) {
        this(storePath, deriveDefaultMachineKeyMaterial());
    }

    /**
     * Explicit key-material constructor enabling deterministic JUnit 5 testing of
     * wrong-key and tamper rejection without mutating system properties.
     */
    public AccountCryptoStore(Path storePath, String machineKeyMaterial) {
        this.storePath = Objects.requireNonNull(storePath, "storePath");
        if (machineKeyMaterial == null || machineKeyMaterial.isEmpty()) {
            throw new IllegalArgumentException("machineKeyMaterial must not be empty");
        }
        this.keyPassphrase = sha256Hex(DOMAIN_SEPARATOR + "|" + machineKeyMaterial).toCharArray();
    }

    public Path getStorePath() {
        return storePath;
    }

    /**
     * Loads and authenticates all saved accounts from {@link #storePath}.
     * Returns an empty list if the vault file does not yet exist.
     */
    public List<AccountRecord> load() throws IOException, GeneralSecurityException {
        if (!Files.exists(storePath)) {
            return new ArrayList<>();
        }
        byte[] raw = Files.readAllBytes(storePath);
        if (raw.length == 0) {
            return new ArrayList<>();
        }
        byte[] plaintext = decrypt(raw);
        String json = new String(plaintext, StandardCharsets.UTF_8);
        return parseAccountsJson(json);
    }

    /**
     * Encrypts and atomically writes all saved accounts to {@link #storePath} with a fresh
     * random 128-bit salt and 96-bit IV on every save.
     */
    public void save(List<AccountRecord> accounts) throws IOException, GeneralSecurityException {
        Objects.requireNonNull(accounts, "accounts");
        Path parent = storePath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        String json = serializeAccountsJson(accounts);
        byte[] encrypted = encrypt(json.getBytes(StandardCharsets.UTF_8));

        Path tmpFile = storePath.resolveSibling(storePath.getFileName() + ".tmp");
        Files.write(tmpFile, encrypted);
        restrictPermissions(tmpFile);
        try {
            Files.move(tmpFile, storePath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(tmpFile, storePath, StandardCopyOption.REPLACE_EXISTING);
        }
        restrictPermissions(storePath);
    }

    public byte[] encrypt(byte[] plaintext) throws GeneralSecurityException {
        byte[] salt = new byte[SALT_LEN];
        byte[] iv = new byte[IV_LEN];
        secureRandom.nextBytes(salt);
        secureRandom.nextBytes(iv);

        byte[] header = new byte[HEADER_LEN];
        System.arraycopy(MAGIC, 0, header, 0, MAGIC.length);
        System.arraycopy(salt, 0, header, MAGIC.length, SALT_LEN);
        System.arraycopy(iv, 0, header, MAGIC.length + SALT_LEN, IV_LEN);

        SecretKey key = deriveKey(salt);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        cipher.updateAAD(header);
        byte[] ciphertext = cipher.doFinal(plaintext);

        ByteBuffer out = ByteBuffer.allocate(HEADER_LEN + ciphertext.length);
        out.put(header);
        out.put(ciphertext);
        return out.array();
    }

    public byte[] decrypt(byte[] blob) throws GeneralSecurityException {
        if (blob == null || blob.length < HEADER_LEN + (GCM_TAG_BITS / 8)) {
            throw new GeneralSecurityException("Encrypted account store is truncated or invalid");
        }
        byte[] header = Arrays.copyOfRange(blob, 0, HEADER_LEN);
        for (int i = 0; i < MAGIC.length; i++) {
            if (header[i] != MAGIC[i]) {
                throw new GeneralSecurityException("Invalid account store header magic");
            }
        }
        byte[] salt = Arrays.copyOfRange(header, MAGIC.length, MAGIC.length + SALT_LEN);
        byte[] iv = Arrays.copyOfRange(header, MAGIC.length + SALT_LEN, HEADER_LEN);
        byte[] ciphertext = Arrays.copyOfRange(blob, HEADER_LEN, blob.length);

        SecretKey key = deriveKey(salt);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        cipher.updateAAD(header);
        return cipher.doFinal(ciphertext);
    }

    private SecretKey deriveKey(byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(keyPassphrase, salt, PBKDF2_ITERATIONS, KEY_BITS);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] keyBytes = factory.generateSecret(spec).getEncoded();
            return new SecretKeySpec(keyBytes, "AES");
        } finally {
            spec.clearPassword();
        }
    }

    private static String serializeAccountsJson(List<AccountRecord> accounts) {
        JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", 1);
        JsonArray arr = new JsonArray();
        for (AccountRecord rec : accounts) {
            JsonObject obj = new JsonObject();
            obj.addProperty("id", rec.id());
            obj.addProperty("username", rec.username());
            obj.addProperty("uuid", rec.uuid().toString());
            obj.addProperty("type", rec.type().name());
            if (rec.serializedAuthJson() != null) {
                obj.addProperty("serializedAuthJson", rec.serializedAuthJson());
            }
            obj.addProperty("lastUsedMs", rec.lastUsedMs());
            arr.add(obj);
        }
        root.add("accounts", arr);
        return GSON.toJson(root);
    }

    private static List<AccountRecord> parseAccountsJson(String json) throws IOException {
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                throw new IOException("Decrypted account store root is not a JSON object");
            }
            JsonObject root = parsed.getAsJsonObject();
            JsonArray arr = root.getAsJsonArray("accounts");
            List<AccountRecord> result = new ArrayList<>();
            if (arr == null) {
                return result;
            }
            for (JsonElement elem : arr) {
                if (!elem.isJsonObject()) {
                    continue;
                }
                JsonObject obj = elem.getAsJsonObject();
                String id = getString(obj, "id");
                String username = getString(obj, "username");
                String uuidStr = getString(obj, "uuid");
                String typeStr = getString(obj, "type");
                String authJson = obj.has("serializedAuthJson") && !obj.get("serializedAuthJson").isJsonNull()
                    ? obj.get("serializedAuthJson").getAsString()
                    : null;
                long lastUsed = obj.has("lastUsedMs") ? obj.get("lastUsedMs").getAsLong() : 0L;
                if (id == null || username == null || uuidStr == null || typeStr == null) {
                    continue;
                }
                result.add(new AccountRecord(
                    id,
                    username,
                    UUID.fromString(uuidStr),
                    AccountRecord.AccountType.valueOf(typeStr),
                    authJson,
                    lastUsed
                ));
            }
            return result;
        } catch (RuntimeException e) {
            throw new IOException("Failed to parse decrypted account store JSON", e);
        }
    }

    private static String getString(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : null;
    }

    private static String deriveDefaultMachineKeyMaterial() {
        StringBuilder sb = new StringBuilder(256);
        sb.append(System.getProperty("user.name", "user")).append('|');
        sb.append(System.getProperty("user.home", "")).append('|');
        sb.append(System.getProperty("os.name", "")).append('|');
        sb.append(System.getProperty("os.arch", "")).append('|');

        // Include Linux machine-id when available for hardware-bound key derivation
        Path machineId = Path.of("/etc/machine-id");
        if (Files.isReadable(machineId)) {
            try {
                sb.append(Files.readString(machineId, StandardCharsets.UTF_8).trim()).append('|');
            } catch (IOException ignored) {
                // Fall back to hostname below
            }
        }
        try {
            sb.append(InetAddress.getLocalHost().getHostName());
        } catch (Throwable ignored) {
            sb.append("localhost");
        }
        return sb.toString();
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >>> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static void restrictPermissions(Path file) {
        try {
            Set<PosixFilePermission> ownerOnly = EnumSet.of(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE
            );
            Files.setPosixFilePermissions(file, ownerOnly);
        } catch (UnsupportedOperationException | IOException ignored) {
            // Non-POSIX filesystem (e.g., Windows)
        }
    }
}
