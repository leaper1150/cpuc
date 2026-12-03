package dev.cpuc.modules.system.account;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable saved account descriptor persisted inside CPUC's AES-256-GCM encrypted vault.
 *
 * @param id                 Unique record identifier
 * @param username           Minecraft profile username
 * @param uuid               Minecraft profile UUID
 * @param type               {@link AccountType#MICROSOFT} or {@link AccountType#OFFLINE}
 * @param serializedAuthJson Serialized {@code JavaAuthManager} JSON blob for Microsoft accounts (null for offline)
 * @param lastUsedMs         Epoch milliseconds when this account was last activated
 */
public record AccountRecord(
    String id,
    String username,
    UUID uuid,
    AccountType type,
    String serializedAuthJson,
    long lastUsedMs
) {
    public enum AccountType {
        MICROSOFT,
        OFFLINE
    }

    public AccountRecord {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Account id must not be blank");
        }
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Account username must not be blank");
        }
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(type, "type");
    }

    public AccountRecord withLastUsed(long timestampMs) {
        return new AccountRecord(id, username, uuid, type, serializedAuthJson, timestampMs);
    }

    public AccountRecord withRefreshedAuth(String newUsername, UUID newUuid, String newSerializedAuthJson, long timestampMs) {
        return new AccountRecord(
            id,
            newUsername != null && !newUsername.isBlank() ? newUsername : username,
            newUuid != null ? newUuid : uuid,
            type,
            newSerializedAuthJson,
            timestampMs
        );
    }

    public boolean isMicrosoft() {
        return type == AccountType.MICROSOFT;
    }

    public boolean isOffline() {
        return type == AccountType.OFFLINE;
    }
}
