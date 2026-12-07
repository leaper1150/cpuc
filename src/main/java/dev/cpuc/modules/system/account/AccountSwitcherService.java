package dev.cpuc.modules.system.account;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.yggdrasil.ProfileResult;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import dev.cpuc.CpucClient;
import dev.cpuc.mixin.system.MinecraftAccountAccessor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import net.lenni0451.commons.httpclient.HttpClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.util.Util;
import net.raphimc.minecraftauth.MinecraftAuth;
import net.raphimc.minecraftauth.java.JavaAuthManager;
import net.raphimc.minecraftauth.java.model.MinecraftProfile;
import net.raphimc.minecraftauth.java.model.MinecraftToken;
import net.raphimc.minecraftauth.msa.model.MsaDeviceCode;
import net.raphimc.minecraftauth.msa.service.impl.DeviceCodeMsaAuthService;

/**
 * Manages CPUC's encrypted account vault, async Microsoft Device-Code OAuth2 login
 * via {@code net.raphimc:MinecraftAuth:5.0.2}, offline dev accounts, and zero-restart
 * live Minecraft {@link User} session swaps.
 */
public final class AccountSwitcherService {
    private static final Pattern VALID_USERNAME = Pattern.compile("^[A-Za-z0-9_]{1,16}$");
    private static volatile AccountSwitcherService instance;

    public enum LoginPhase {
        IDLE,
        REQUESTING_CODE,
        WAITING_FOR_USER,
        EXCHANGING_TOKEN,
        SUCCESS,
        ERROR,
        CANCELLED
    }

    public record LoginSession(
        LoginPhase phase,
        String verificationUri,
        String directVerificationUri,
        String userCode,
        long expiresAtMs,
        String message
    ) {
        public static LoginSession idle() {
            return new LoginSession(LoginPhase.IDLE, "", "", "", 0L, "");
        }

        public boolean isActive() {
            return phase == LoginPhase.REQUESTING_CODE
                || phase == LoginPhase.WAITING_FOR_USER
                || phase == LoginPhase.EXCHANGING_TOKEN;
        }
    }

    private final AccountCryptoStore store;
    private final CopyOnWriteArrayList<AccountRecord> accounts = new CopyOnWriteArrayList<>();
    private final AtomicReference<LoginSession> loginSession = new AtomicReference<>(LoginSession.idle());
    private final Object authThreadLock = new Object();

    private volatile Thread loginThread;
    private volatile boolean switching;
    private volatile String activeAccountId;
    private volatile String statusMessage = "";
    private volatile boolean statusIsError;
    private volatile long statusTimestampMs;

    public AccountSwitcherService(AccountCryptoStore store) {
        this.store = store;
    }

    public static synchronized AccountSwitcherService initialize(Path configDir) {
        AccountCryptoStore cryptoStore = new AccountCryptoStore(configDir.resolve("accounts.enc"));
        AccountSwitcherService svc = new AccountSwitcherService(cryptoStore);
        svc.loadFromDisk();
        instance = svc;
        return svc;
    }

    public static AccountSwitcherService getInstance() {
        return instance;
    }

    public void loadFromDisk() {
        try {
            List<AccountRecord> loaded = store.load();
            loaded.sort(Comparator.comparingLong(AccountRecord::lastUsedMs).reversed());
            accounts.clear();
            accounts.addAll(loaded);
            syncActiveAccountFromMinecraft();
        } catch (Exception e) {
            CpucClient.LOGGER.warn("[CPUC] Could not load encrypted account vault; starting empty", e);
            setStatus("Vault could not be decrypted (key changed or corrupted)", true);
        }
    }

    public synchronized void saveToDisk() {
        try {
            store.save(new ArrayList<>(accounts));
        } catch (Exception e) {
            CpucClient.LOGGER.warn("[CPUC] Failed to save encrypted account vault", e);
            setStatus("Failed to save encrypted account vault", true);
        }
    }

    public List<AccountRecord> getAccounts() {
        return List.copyOf(accounts);
    }

    public String getActiveAccountId() {
        syncActiveAccountFromMinecraft();
        return activeAccountId;
    }

    public LoginSession getLoginSession() {
        return loginSession.get();
    }

    public boolean isSwitching() {
        return switching;
    }

    public String getStatusMessage() {
        return statusMessage;
    }

    public boolean isStatusError() {
        return statusIsError;
    }

    public long getStatusTimestampMs() {
        return statusTimestampMs;
    }

    public void syncActiveAccountFromMinecraft() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getUser() == null) {
            return;
        }
        User current = mc.getUser();
        UUID currentUuid = current.getProfileId();
        String currentName = current.getName();
        for (AccountRecord rec : accounts) {
            if (currentUuid != null && currentUuid.equals(rec.uuid())) {
                activeAccountId = rec.id();
                return;
            }
        }
        for (AccountRecord rec : accounts) {
            if (currentName != null && currentName.equalsIgnoreCase(rec.username())) {
                activeAccountId = rec.id();
                return;
            }
        }
    }

    public boolean isRecordActive(AccountRecord rec) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getUser() != null) {
            User current = mc.getUser();
            if (current.getProfileId() != null && current.getProfileId().equals(rec.uuid())) {
                return true;
            }
        }
        return rec.id().equals(activeAccountId);
    }

    /**
     * Adds an offline/development account using Minecraft's standard deterministic offline UUID.
     */
    public AccountRecord addOfflineAccount(String rawUsername) {
        String trimmed = rawUsername == null ? "" : rawUsername.trim();
        if (!VALID_USERNAME.matcher(trimmed).matches()) {
            setStatus("Username must be 1-16 chars (A-Z, 0-9, _)", true);
            return null;
        }
        UUID offlineUuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + trimmed).getBytes(StandardCharsets.UTF_8));
        long now = System.currentTimeMillis();

        for (int i = 0; i < accounts.size(); i++) {
            AccountRecord existing = accounts.get(i);
            if (existing.isOffline() && existing.username().equalsIgnoreCase(trimmed)) {
                AccountRecord updated = existing.withLastUsed(now);
                accounts.set(i, updated);
                saveToDisk();
                setStatus("Offline account '" + trimmed + "' ready", false);
                return updated;
            }
        }

        AccountRecord record = new AccountRecord(
            UUID.randomUUID().toString(),
            trimmed,
            offlineUuid,
            AccountRecord.AccountType.OFFLINE,
            null,
            now
        );
        accounts.add(0, record);
        saveToDisk();
        setStatus("Added offline account '" + trimmed + "'", false);
        return record;
    }

    public void removeAccount(String accountId) {
        if (accountId == null) {
            return;
        }
        boolean removed = accounts.removeIf(r -> r.id().equals(accountId));
        if (removed) {
            if (accountId.equals(activeAccountId)) {
                activeAccountId = null;
            }
            saveToDisk();
            setStatus("Account removed from vault", false);
        }
    }

    /**
     * Starts an asynchronous Microsoft OAuth2 Device-Code login flow using MinecraftAuth 5.0.2.
     * Exposes verification URL and user code live, copies the code to clipboard, and opens
     * the system browser automatically.
     */
    public void startMicrosoftDeviceCodeLogin() {
        cancelMicrosoftLogin();
        loginSession.set(new LoginSession(
            LoginPhase.REQUESTING_CODE,
            "",
            "",
            "",
            0L,
            "Requesting Microsoft device code..."
        ));

        Thread worker = new Thread(() -> {
            try {
                HttpClient httpClient = MinecraftAuth.createHttpClient();
                JavaAuthManager authManager = JavaAuthManager.create(httpClient)
                    .login(DeviceCodeMsaAuthService::new, (Consumer<MsaDeviceCode>) deviceCode -> {
                        String url = deviceCode.getVerificationUri();
                        String directUrl = deviceCode.getDirectVerificationUri();
                        String code = deviceCode.getUserCode();
                        loginSession.set(new LoginSession(
                            LoginPhase.WAITING_FOR_USER,
                            url != null ? url : "https://www.microsoft.com/link",
                            directUrl != null && !directUrl.isBlank() ? directUrl : url,
                            code != null ? code : "",
                            deviceCode.getExpireTimeMs(),
                            "Code copied! Sign in at microsoft.com/link"
                        ));
                        copyToClipboardOnRenderThread(code);
                        openUriSafely(directUrl != null && !directUrl.isBlank() ? directUrl : url);
                    });

                if (Thread.currentThread().isInterrupted()) {
                    loginSession.set(LoginSession.idle());
                    return;
                }

                loginSession.set(new LoginSession(
                    LoginPhase.EXCHANGING_TOKEN,
                    loginSession.get().verificationUri(),
                    loginSession.get().directVerificationUri(),
                    loginSession.get().userCode(),
                    loginSession.get().expiresAtMs(),
                    "Exchanging Xbox Live & Minecraft tokens..."
                ));

                MinecraftToken mcToken = authManager.getMinecraftToken().getUpToDate();
                MinecraftProfile profile = authManager.getMinecraftProfile().getUpToDate();
                JsonObject serialized = JavaAuthManager.toJson(authManager);

                AccountRecord saved = upsertMicrosoftAccount(profile.getName(), profile.getId(), serialized.toString());
                applyUserOnRenderThread(
                    new User(profile.getName(), profile.getId(), mcToken.getToken(), Optional.empty(), Optional.empty()),
                    true,
                    saved.id(),
                    "Signed in as " + profile.getName()
                );

                loginSession.set(new LoginSession(
                    LoginPhase.SUCCESS,
                    "",
                    "",
                    "",
                    0L,
                    "Signed in as " + profile.getName()
                ));
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                loginSession.set(LoginSession.idle());
            } catch (Exception e) {
                String msg = e.getMessage() != null && !e.getMessage().isBlank()
                    ? e.getMessage()
                    : e.getClass().getSimpleName();
                CpucClient.LOGGER.warn("[CPUC] Microsoft Device-Code login failed: {}", msg);
                loginSession.set(new LoginSession(
                    LoginPhase.ERROR,
                    "",
                    "",
                    "",
                    0L,
                    "Login failed: " + msg
                ));
                setStatus("Microsoft login failed: " + msg, true);
            }
        }, "CPUC-MS-DeviceCode-Auth");
        worker.setDaemon(true);
        synchronized (authThreadLock) {
            this.loginThread = worker;
        }
        worker.start();
    }

    public void cancelMicrosoftLogin() {
        synchronized (authThreadLock) {
            if (loginThread != null && loginThread.isAlive()) {
                loginThread.interrupt();
            }
            loginThread = null;
        }
        loginSession.set(LoginSession.idle());
    }

    public void dismissLoginOverlay() {
        if (!loginSession.get().isActive()) {
            loginSession.set(LoginSession.idle());
        }
    }

    /**
     * Switches the live Minecraft {@link User} to {@code record} without restarting the game.
     * For Microsoft accounts, refreshes the token off-thread first if expired and updates the encrypted store.
     */
    public void switchToAccount(AccountRecord record) {
        if (record == null || switching) {
            return;
        }
        if (record.isOffline()) {
            User offlineUser = new User(record.username(), record.uuid(), "0", Optional.empty(), Optional.empty());
            touchLastUsed(record.id());
            applyUserOnRenderThread(offlineUser, false, record.id(), "Switched to offline account " + record.username());
            return;
        }

        if (record.serializedAuthJson() == null || record.serializedAuthJson().isBlank()) {
            setStatus("Account credentials missing, please log in with Microsoft again", true);
            return;
        }

        switching = true;
        setStatus("Refreshing session for " + record.username() + "...", false);

        Thread switchWorker = new Thread(() -> {
            try {
                HttpClient httpClient = MinecraftAuth.createHttpClient();
                JsonObject authJson = JsonParser.parseString(record.serializedAuthJson()).getAsJsonObject();
                JavaAuthManager authManager = JavaAuthManager.fromJson(httpClient, authJson);

                MinecraftToken mcToken = authManager.getMinecraftToken().getUpToDate();
                MinecraftProfile profile = authManager.getMinecraftProfile().getUpToDate();
                String refreshedJson = JavaAuthManager.toJson(authManager).toString();

                long now = System.currentTimeMillis();
                AccountRecord updated = record.withRefreshedAuth(profile.getName(), profile.getId(), refreshedJson, now);
                replaceAccount(updated);
                saveToDisk();

                User onlineUser = new User(
                    profile.getName(),
                    profile.getId(),
                    mcToken.getToken(),
                    Optional.empty(),
                    Optional.empty()
                );
                applyUserOnRenderThread(onlineUser, true, updated.id(), "Switched to " + profile.getName());
            } catch (Exception e) {
                String msg = e.getMessage() != null && !e.getMessage().isBlank()
                    ? e.getMessage()
                    : e.getClass().getSimpleName();
                CpucClient.LOGGER.warn("[CPUC] Failed to refresh Microsoft session for {}: {}", record.username(), msg);
                setStatus("Token refresh failed: " + msg, true);
            } finally {
                switching = false;
            }
        }, "CPUC-Account-Switch");
        switchWorker.setDaemon(true);
        switchWorker.start();
    }

    public void copyToClipboardOnRenderThread(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.execute(() -> {
                if (mc.keyboardHandler != null) {
                    mc.keyboardHandler.setClipboard(text);
                }
            });
        }
    }

    public void openUriSafely(String uri) {
        if (uri == null || uri.isBlank()) {
            return;
        }
        try {
            Util.getPlatform().openUri(uri);
        } catch (Throwable t) {
            CpucClient.LOGGER.warn("[CPUC] Could not open browser URI {}", uri, t);
        }
    }

    private AccountRecord upsertMicrosoftAccount(String username, UUID uuid, String serializedAuthJson) {
        long now = System.currentTimeMillis();
        for (int i = 0; i < accounts.size(); i++) {
            AccountRecord existing = accounts.get(i);
            if (existing.isMicrosoft() && existing.uuid().equals(uuid)) {
                AccountRecord updated = existing.withRefreshedAuth(username, uuid, serializedAuthJson, now);
                accounts.set(i, updated);
                saveToDisk();
                return updated;
            }
        }
        AccountRecord created = new AccountRecord(
            UUID.randomUUID().toString(),
            username,
            uuid,
            AccountRecord.AccountType.MICROSOFT,
            serializedAuthJson,
            now
        );
        accounts.add(0, created);
        saveToDisk();
        return created;
    }

    private void replaceAccount(AccountRecord updated) {
        for (int i = 0; i < accounts.size(); i++) {
            if (accounts.get(i).id().equals(updated.id())) {
                accounts.set(i, updated);
                return;
            }
        }
    }

    private void touchLastUsed(String id) {
        long now = System.currentTimeMillis();
        for (int i = 0; i < accounts.size(); i++) {
            AccountRecord r = accounts.get(i);
            if (r.id().equals(id)) {
                accounts.set(i, r.withLastUsed(now));
                saveToDisk();
                return;
            }
        }
    }

    private void applyUserOnRenderThread(User newUser, boolean online, String recordId, String feedback) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            activeAccountId = recordId;
            setStatus(feedback, false);
            return;
        }
        mc.execute(() -> {
            try {
                MinecraftAccountAccessor accessor = (MinecraftAccountAccessor) (Object) mc;
                accessor.cpuc$setUser(newUser);
                accessor.cpuc$setProfileFuture(CompletableFuture.completedFuture(
                    new ProfileResult(new GameProfile(newUser.getProfileId(), newUser.getName()))
                ));

                UserApiService apiService = UserApiService.OFFLINE;
                if (online) {
                    try {
                        YggdrasilAuthenticationService ygg = new YggdrasilAuthenticationService(mc.getProxy());
                        apiService = ygg.createUserApiService(newUser.getAccessToken());
                    } catch (Throwable t) {
                        CpucClient.LOGGER.debug("[CPUC] Falling back to offline UserApiService after swap", t);
                    }
                }
                accessor.cpuc$setUserApiService(apiService);
                accessor.cpuc$setProfileKeyPairManager(
                    online && apiService != UserApiService.OFFLINE
                        ? ProfileKeyPairManager.create(apiService, newUser, mc.gameDirectory.toPath())
                        : ProfileKeyPairManager.EMPTY_KEY_MANAGER
                );

                activeAccountId = recordId;
                setStatus(feedback, false);
                CpucClient.LOGGER.info("[CPUC] Live session swapped to {} ({})", newUser.getName(), online ? "Microsoft" : "Offline");
            } catch (Throwable t) {
                CpucClient.LOGGER.error("[CPUC] Failed to apply swapped Minecraft User", t);
                setStatus("Session swap error: " + t.getMessage(), true);
            }
        });
    }

    private void setStatus(String message, boolean error) {
        this.statusMessage = message == null ? "" : message;
        this.statusIsError = error;
        this.statusTimestampMs = System.currentTimeMillis();
    }
}
