package dev.cpuc.mixin.system;

import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.yggdrasil.ProfileResult;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Mutable field accessors on {@link Minecraft} enabling zero-restart live session swaps
 * for CPUC's In-Game Account Switcher.
 */
@Mixin(Minecraft.class)
public interface MinecraftAccountAccessor {
    @Accessor("user")
    @Mutable
    void cpuc$setUser(User user);

    @Accessor("profileFuture")
    @Mutable
    void cpuc$setProfileFuture(CompletableFuture<ProfileResult> profileFuture);

    @Accessor("userApiService")
    @Mutable
    void cpuc$setUserApiService(UserApiService userApiService);

    @Accessor("profileKeyPairManager")
    @Mutable
    void cpuc$setProfileKeyPairManager(ProfileKeyPairManager profileKeyPairManager);
}
