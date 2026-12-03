package dev.cpuc.mixin.qol;

import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.modules.qol.CompactChatDeduplicator;
import dev.cpuc.modules.qol.CompactChatModule;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Adds a sleek frosted-glass live chat search filter bar to Minecraft 26.2's {@link ChatScreen},
 * backed by {@link ChatComponent#setVisibleMessageFilter(java.util.function.Predicate)}.
 * Supports Ctrl+F quick-focus and automatically resets the chat filter when closing chat.
 */
@Mixin(ChatScreen.class)
public abstract class ChatScreenSearchMixin extends Screen {
    @Shadow
    protected EditBox input;

    @Unique
    private EditBox cpuc$searchBox;

    @Unique
    private int cpuc$searchPanelX;

    @Unique
    private int cpuc$searchPanelY;

    @Unique
    private int cpuc$searchPanelW;

    @Unique
    private int cpuc$searchPanelH;

    protected ChatScreenSearchMixin(Component title) {
        super(title);
    }

    @Inject(method = "init()V", at = @At("TAIL"))
    private void cpuc$initChatSearch(CallbackInfo ci) {
        CompactChatModule module = cpuc$getModule();
        if (module == null || !module.isChatSearchEnabled()) {
            this.cpuc$searchBox = null;
            return;
        }

        cpuc$layoutSearchBounds();
        EditBox box = new EditBox(
            this.font,
            this.cpuc$searchPanelX + 18,
            this.cpuc$searchPanelY + 4,
            Math.max(40, this.cpuc$searchPanelW - 24),
            11,
            Component.literal("Search chat")
        );
        box.setMaxLength(96);
        box.setBordered(false);
        box.setHint(Component.literal("Search chat... (Ctrl+F)"));
        box.setValue(module.getActiveSearchQuery());
        box.setResponder(query -> {
            CompactChatModule m = cpuc$getModule();
            if (m != null) {
                m.setActiveSearchQuery(query);
            }
            cpuc$applySearchFilter(query);
        });
        this.cpuc$searchBox = box;
        this.addWidget(box);

        if (!module.getActiveSearchQuery().isEmpty()) {
            cpuc$applySearchFilter(module.getActiveSearchQuery());
        }
    }

    @Inject(method = "resize(II)V", at = @At("TAIL"))
    private void cpuc$resizeChatSearch(int width, int height, CallbackInfo ci) {
        if (this.cpuc$searchBox == null) {
            return;
        }
        cpuc$layoutSearchBounds();
        this.cpuc$searchBox.setPosition(this.cpuc$searchPanelX + 18, this.cpuc$searchPanelY + 4);
        this.cpuc$searchBox.setWidth(Math.max(40, this.cpuc$searchPanelW - 24));
    }

    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", at = @At("TAIL"))
    private void cpuc$renderChatSearch(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        if (this.cpuc$searchBox == null) {
            return;
        }
        CompactChatModule module = cpuc$getModule();
        if (module == null || !module.isChatSearchEnabled()) {
            return;
        }

        CpucClient cpuc = CpucClient.getInstance();
        Theme theme = cpuc != null && cpuc.themeManager() != null ? cpuc.themeManager().getRenderedTheme() : null;
        GlassStyle style = cpuc != null && cpuc.themeManager() != null ? cpuc.currentGlassStyle() : GlassStyle.PRISM_DEFAULT;
        boolean focused = this.cpuc$searchBox.isFocused();
        boolean hasQuery = !this.cpuc$searchBox.getValue().isBlank();
        int accent = theme != null ? theme.accentPrimary() : 0xFF38BDF8;

        CornerRadii radii = CornerRadii.uniform(6.0f);
        GlassRenderer.drawGlassPanel(
            graphics,
            this.cpuc$searchPanelX,
            this.cpuc$searchPanelY,
            this.cpuc$searchPanelW,
            this.cpuc$searchPanelH,
            radii,
            style,
            0.50f,
            focused ? 0.30f : (hasQuery ? 0.18f : 0.05f)
        );
        GlassRenderer.drawRoundedRect(
            graphics,
            this.cpuc$searchPanelX,
            this.cpuc$searchPanelY,
            this.cpuc$searchPanelW,
            this.cpuc$searchPanelH,
            radii,
            GlassRenderer.withAlpha(accent, focused ? 0.08f : 0.0f),
            GlassRenderer.withAlpha(focused || hasQuery ? accent : 0xFFFFFFFF, focused ? 0.85f : (hasQuery ? 0.55f : 0.16f)),
            focused ? 1.1f : 0.75f
        );

        GlassRenderer.drawProceduralIcon(
            graphics,
            IconId.SEARCH,
            this.cpuc$searchPanelX + 5.0f,
            this.cpuc$searchPanelY + 4.0f,
            9.0f,
            focused || hasQuery ? accent : GlassRenderer.withAlpha(0xFFCBD5E1, 0.82f)
        );

        this.cpuc$searchBox.extractWidgetRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Inject(method = "mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z", at = @At("HEAD"), cancellable = true)
    private void cpuc$onSearchMouseClicked(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        if (this.cpuc$searchBox == null || event == null) {
            return;
        }
        double mx = event.x();
        double my = event.y();
        boolean inside = mx >= this.cpuc$searchPanelX
            && mx <= this.cpuc$searchPanelX + this.cpuc$searchPanelW
            && my >= this.cpuc$searchPanelY
            && my <= this.cpuc$searchPanelY + this.cpuc$searchPanelH;

        if (inside) {
            if (this.input != null) {
                this.input.setFocused(false);
            }
            this.setFocused(this.cpuc$searchBox);
            this.cpuc$searchBox.setFocused(true);
            this.cpuc$searchBox.mouseClicked(event, doubleClick);
            cir.setReturnValue(true);
        } else if (this.cpuc$searchBox.isFocused()) {
            this.cpuc$searchBox.setFocused(false);
            if (this.input != null) {
                this.setFocused(this.input);
                this.input.setFocused(true);
            }
        }
    }

    @Inject(method = "keyPressed(Lnet/minecraft/client/input/KeyEvent;)Z", at = @At("HEAD"), cancellable = true)
    private void cpuc$onSearchKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (this.cpuc$searchBox == null || event == null) {
            return;
        }

        // Ctrl+F focuses the chat search bar cleanly
        boolean ctrlDown = (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0;
        if (ctrlDown && event.key() == GLFW.GLFW_KEY_F) {
            if (this.input != null) {
                this.input.setFocused(false);
            }
            this.setFocused(this.cpuc$searchBox);
            this.cpuc$searchBox.setFocused(true);
            cir.setReturnValue(true);
            return;
        }

        if (!this.cpuc$searchBox.isFocused()) {
            return;
        }

        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            if (!this.cpuc$searchBox.getValue().isEmpty()) {
                this.cpuc$searchBox.setValue("");
                cir.setReturnValue(true);
                return;
            }
            this.cpuc$searchBox.setFocused(false);
            if (this.input != null) {
                this.setFocused(this.input);
                this.input.setFocused(true);
            }
            cir.setReturnValue(true);
            return;
        }

        if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
            this.cpuc$searchBox.setFocused(false);
            if (this.input != null) {
                this.setFocused(this.input);
                this.input.setFocused(true);
            }
            cir.setReturnValue(true);
            return;
        }

        if (this.cpuc$searchBox.keyPressed(event)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "removed()V", at = @At("HEAD"))
    private void cpuc$clearSearchOnClose(CallbackInfo ci) {
        CompactChatModule module = cpuc$getModule();
        if (module != null) {
            module.setActiveSearchQuery("");
        }
        cpuc$applySearchFilter("");
        this.cpuc$searchBox = null;
    }

    @Unique
    private void cpuc$layoutSearchBounds() {
        this.cpuc$searchPanelW = Math.min(164, Math.max(110, this.width / 4));
        this.cpuc$searchPanelH = 17;
        this.cpuc$searchPanelX = this.width - this.cpuc$searchPanelW - 6;
        this.cpuc$searchPanelY = this.height - 34;
    }

    @Unique
    private void cpuc$applySearchFilter(String query) {
        if (this.minecraft == null || this.minecraft.gui == null || this.minecraft.gui.hud == null) {
            return;
        }
        ChatComponent chat = this.minecraft.gui.hud.getChat();
        if (chat == null) {
            return;
        }
        if (query == null || query.isBlank()) {
            chat.setVisibleMessageFilter(msg -> true);
        } else {
            final String needle = query;
            chat.setVisibleMessageFilter(msg -> msg != null && CompactChatDeduplicator.matchesSearch(msg.content().getString(), needle));
        }
    }

    @Unique
    private static CompactChatModule cpuc$getModule() {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return null;
        }
        return cpuc.moduleManager().getByClass(CompactChatModule.class).orElse(null);
    }
}
