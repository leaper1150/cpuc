package dev.cpuc.modules.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cpuc.modules.system.account.AccountCryptoStore;
import dev.cpuc.modules.system.account.AccountRecord;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * JUnit 5 verification suite for {@link AccountCryptoStore} AES-256-GCM authenticated encryption.
 */
final class AccountCryptoStoreTest {
    private static final String SECRET_TOKEN_PAYLOAD = "{\"msaToken\":\"SUPER_SECRET_REFRESH_TOKEN_99421\",\"mcToken\":\"eyJhbGciOiJIUzI1NiJ9.secret\"}";

    @TempDir
    Path tempDir;

    @Test
    void roundTripEncryptionPreservesMicrosoftAndOfflineRecords() throws Exception {
        Path vault = tempDir.resolve("accounts.enc");
        AccountCryptoStore store = new AccountCryptoStore(vault, "machine-key-alpha-01");

        List<AccountRecord> input = List.of(
            new AccountRecord(
                "acc-ms-1",
                "CrystalPro",
                UUID.fromString("11111111-2222-3333-4444-555555555555"),
                AccountRecord.AccountType.MICROSOFT,
                SECRET_TOKEN_PAYLOAD,
                1_750_000_000_000L
            ),
            new AccountRecord(
                "acc-off-1",
                "DevTester",
                UUID.nameUUIDFromBytes("OfflinePlayer:DevTester".getBytes(StandardCharsets.UTF_8)),
                AccountRecord.AccountType.OFFLINE,
                null,
                1_750_000_005_000L
            )
        );

        store.save(input);
        assertTrue(Files.exists(vault), "Encrypted vault file should be created");

        // Ensure plaintext tokens and usernames are NEVER present on disk
        byte[] rawDisk = Files.readAllBytes(vault);
        String rawAsText = new String(rawDisk, StandardCharsets.ISO_8859_1);
        assertFalse(rawAsText.contains("SUPER_SECRET_REFRESH_TOKEN_99421"), "Plaintext token must never appear on disk");
        assertFalse(rawAsText.contains("CrystalPro"), "Account username should be encrypted on disk");

        // Reload with fresh store instance using identical machine key
        AccountCryptoStore reader = new AccountCryptoStore(vault, "machine-key-alpha-01");
        List<AccountRecord> loaded = reader.load();
        assertEquals(input, loaded);
    }

    @Test
    void eachSaveUsesFreshRandomSaltAndIv() throws Exception {
        Path vault1 = tempDir.resolve("a1.enc");
        Path vault2 = tempDir.resolve("a2.enc");
        AccountCryptoStore s1 = new AccountCryptoStore(vault1, "same-key-material");
        AccountCryptoStore s2 = new AccountCryptoStore(vault2, "same-key-material");

        List<AccountRecord> records = List.of(
            new AccountRecord("id-1", "Steve", UUID.randomUUID(), AccountRecord.AccountType.OFFLINE, null, 1234L)
        );
        s1.save(records);
        s2.save(records);

        byte[] bytes1 = Files.readAllBytes(vault1);
        byte[] bytes2 = Files.readAllBytes(vault2);
        assertFalse(Arrays.equals(bytes1, bytes2), "Two saves of identical records must produce distinct ciphertexts (random salt + 96-bit IV)");
    }

    @Test
    void wrongMachineKeyIsRejectedByGcmAuthentication() throws Exception {
        Path vault = tempDir.resolve("accounts.enc");
        AccountCryptoStore writer = new AccountCryptoStore(vault, "correct-machine-key");
        writer.save(List.of(
            new AccountRecord("id-ms", "PlayerOne", UUID.randomUUID(), AccountRecord.AccountType.MICROSOFT, SECRET_TOKEN_PAYLOAD, 999L)
        ));

        AccountCryptoStore wrongReader = new AccountCryptoStore(vault, "wrong-machine-key");
        assertThrows(GeneralSecurityException.class, wrongReader::load);
    }

    @Test
    void tamperedCiphertextIsRejected() throws Exception {
        Path vault = tempDir.resolve("accounts.enc");
        AccountCryptoStore store = new AccountCryptoStore(vault, "tamper-test-key");
        store.save(List.of(
            new AccountRecord("id-ms", "PlayerTwo", UUID.randomUUID(), AccountRecord.AccountType.MICROSOFT, SECRET_TOKEN_PAYLOAD, 500L)
        ));

        byte[] raw = Files.readAllBytes(vault);
        // Flip a bit inside the ciphertext payload (after 36-byte header)
        raw[raw.length - 5] ^= 0x01;
        Files.write(vault, raw);

        assertThrows(GeneralSecurityException.class, store::load);
    }

    @Test
    void tamperedHeaderAadIsRejected() throws Exception {
        Path vault = tempDir.resolve("accounts.enc");
        AccountCryptoStore store = new AccountCryptoStore(vault, "aad-test-key");
        store.save(List.of(
            new AccountRecord("id-off", "PlayerThree", UUID.randomUUID(), AccountRecord.AccountType.OFFLINE, null, 500L)
        ));

        byte[] raw = Files.readAllBytes(vault);
        // Flip a bit inside the 12-byte IV (offset 24..35), bound via GCM AAD
        raw[26] ^= 0x40;
        Files.write(vault, raw);

        assertThrows(GeneralSecurityException.class, store::load);
    }

    @Test
    void emptyAndMissingStoreAreHandledGracefully() throws Exception {
        Path missingVault = tempDir.resolve("nonexistent.enc");
        AccountCryptoStore store = new AccountCryptoStore(missingVault, "empty-key");
        assertTrue(store.load().isEmpty(), "Missing vault should load as empty list");

        // Save and reload an explicitly empty account list
        store.save(List.of());
        assertTrue(Files.exists(missingVault));
        assertTrue(store.load().isEmpty());

        // Truncated/corrupted file must fail authentication instead of silently returning garbage
        Files.write(missingVault, "CPUCENC1short".getBytes(StandardCharsets.US_ASCII));
        assertThrows(GeneralSecurityException.class, store::load);
        assertNotEquals(0, Files.size(missingVault));
    }
}
