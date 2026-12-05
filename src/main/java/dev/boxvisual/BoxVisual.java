package dev.boxvisual;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.option.ParticlesMode;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

/**
 * BoxVisual (lite rewrite) for Minecraft 1.21.4, Fabric, Yarn mappings.
 * Single file, no mixins, no AWT: everything uses vanilla DrawContext / TextRenderer.
 */
public class BoxVisual implements ClientModInitializer {

    // ---------- colors ----------
    static final int ACCENT = 0xFF8B5CF6;
    static final int CARD = 0xFF1A1A1E;
    static final int WHITE = 0xFFFFFFFF;

    // ---------- modules ----------
    enum M {
        WATERMARK("Watermark"),
        FPS("FPS"),
        PING("Ping"),
        COORDS("Coordinates"),
        CPS("CPS"),
        KEYS("Keystrokes"),
        ARMOR("Armor HUD"),
        POTIONS("Potion HUD"),
        TARGET("Target HP"),
        OPT("Optimizer");

        final String label;
        boolean on = true;

        M(String label) {
            this.label = label;
        }
    }

    // ---------- state ----------
    static float scale = 1.0f;
    static KeyBinding guiKey;

    // target hud
    static LivingEntity target;
    static long targetTime;

    // cps
    static final Deque<Long> lmb = new ArrayDeque<>();
    static final Deque<Long> rmb = new ArrayDeque<>();
    static boolean lastL, lastR;

    // optimizer (original values are saved in the config so they survive restarts)
    static int oPart = -1, oShadow = 1, oBlend = 2, oCloud = 2;
    static boolean applied;

    static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("boxvisual.json");
    }

    // ---------- init ----------
    @Override
    public void onInitializeClient() {
        load();

        guiKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.boxvisual.gui", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, "category.boxvisual"));

        HudRenderCallback.EVENT.register(BoxVisual::renderHud);
        ClientTickEvents.END_CLIENT_TICK.register(BoxVisual::tick);

        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (world.isClient() && entity instanceof LivingEntity le) {
                target = le;
                targetTime = System.currentTimeMillis();
            }
            return ActionResult.PASS;
        });
    }

    // ---------- tick ----------
    static void tick(MinecraftClient mc) {
        while (guiKey.wasPressed()) {
            if (mc.currentScreen == null) {
                mc.setScreen(new BVScreen());
            }
        }
        optimizerTick(mc);
    }

    // ---------- optimizer ----------
    static void optimizerTick(MinecraftClient mc) {
        GameOptions o = mc.options;
        if (o == null) return;

        if (M.OPT.on && !applied) {
            if (oPart < 0) {
                oPart = o.getParticles().getValue().ordinal();
                oShadow = o.getEntityShadows().getValue() ? 1 : 0;
                oBlend = o.getBiomeBlendRadius().getValue();
                oCloud = o.getCloudRenderMode().getValue().ordinal();
                save();
            }
            o.getParticles().setValue(ParticlesMode.MINIMAL);
            o.getEntityShadows().setValue(false);
            o.getBiomeBlendRadius().setValue(0);
            o.getCloudRenderMode().setValue(CloudRenderMode.OFF);
            applied = true;
        } else if (!M.OPT.on && oPart >= 0) {
            o.getParticles().setValue(ParticlesMode.values()[oPart]);
            o.getEntityShadows().setValue(oShadow == 1);
            o.getBiomeBlendRadius().setValue(oBlend);
            o.getCloudRenderMode().setValue(CloudRenderMode.values()[oCloud]);
            oPart = -1;
            applied = false;
            save();
        }
    }

    // ---------- config ----------
    static void load() {
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject o = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
            for (M m : M.values()) {
                if (o.has(m.name())) m.on = o.get(m.name()).getAsBoolean();
            }
            if (o.has("scale")) scale = clamp(o.get("scale").getAsFloat(), 0.5f, 2.0f);
            if (o.has("oPart")) oPart = o.get("oPart").getAsInt();
            if (o.has("oShadow")) oShadow = o.get("oShadow").getAsInt();
            if (o.has("oBlend")) oBlend = o.get("oBlend").getAsInt();
            if (o.has("oCloud")) oCloud = o.get("oCloud").getAsInt();
        } catch (Exception ignored) {
        }
    }

    static void save() {
        try {
            JsonObject o = new JsonObject();
            for (M m : M.values()) o.addProperty(m.name(), m.on);
            o.addProperty("scale", scale);
            o.addProperty("oPart", oPart);
            o.addProperty("oShadow", oShadow);
            o.addProperty("oBlend", oBlend);
            o.addProperty("oCloud", oCloud);
            Path f = file();
            Files.createDirectories(f.getParent());
            Files.writeString(f, new GsonBuilder().setPrettyPrinting().create().toJson(o));
        } catch (Exception ignored) {
        }
    }

    static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---------- cps ----------
    static void trackClicks(MinecraftClient mc) {
        boolean l = mc.options.attackKey.isPressed();
        boolean r = mc.options.useKey.isPressed();
        long now = System.currentTimeMillis();
        if (l && !lastL) lmb.addLast(now);
        if (r && !lastR) rmb.addLast(now);
        lastL = l;
        lastR = r;
    }

    static int cps(Deque<Long> d) {
        long now = System.currentTimeMillis();
        while (!d.isEmpty() && now - d.peekFirst() > 1000L) d.pollFirst();
        return d.size();
    }

    // ---------- hud ----------
    static void renderHud(DrawContext ctx, RenderTickCounter tickCounter) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;

        trackClicks(mc);

        TextRenderer tr = mc.textRenderer;
        float s = scale;
        int w = (int) (ctx.getScaledWindowWidth() / s);
        int h = (int) (ctx.getScaledWindowHeight() / s);

        ctx.getMatrices().push();
        ctx.getMatrices().scale(s, s, 1.0f);

        // left column: watermark / fps / ping / coords / cps
        int y = 4;
        if (M.WATERMARK.on) {
            ctx.drawText(tr, "BoxVisual", 4, y, ACCENT, true);
            y += 11;
        }
        if (M.FPS.on) {
            ctx.drawText(tr, "FPS: " + mc.getCurrentFps(), 4, y, WHITE, true);
            y += 11;
        }
        if (M.PING.on) {
            int ping = 0;
            if (mc.getNetworkHandler() != null) {
                PlayerListEntry e = mc.getNetworkHandler().getPlayerListEntry(mc.player.getUuid());
                if (e != null) ping = e.getLatency();
            }
            ctx.drawText(tr, "Ping: " + ping + " ms", 4, y, WHITE, true);
            y += 11;
        }
        if (M.COORDS.on) {
            String c = String.format(Locale.ROOT, "XYZ: %.1f %.1f %.1f",
                    mc.player.getX(), mc.player.getY(), mc.player.getZ());
            ctx.drawText(tr, c, 4, y, WHITE, true);
            y += 11;
        }
        if (M.CPS.on) {
            ctx.drawText(tr, "CPS: " + cps(lmb) + " | " + cps(rmb), 4, y, WHITE, true);
        }

        // keystrokes (bottom-left)
        if (M.KEYS.on) {
            int ky = h - 72;
            GameOptions o = mc.options;
            key(ctx, tr, "W", 27, ky, 21, 21, o.forwardKey.isPressed());
            key(ctx, tr, "A", 4, ky + 23, 21, 21, o.leftKey.isPressed());
            key(ctx, tr, "S", 27, ky + 23, 21, 21, o.backKey.isPressed());
            key(ctx, tr, "D", 50, ky + 23, 21, 21, o.rightKey.isPressed());
            key(ctx, tr, "L:" + cps(lmb), 4, ky + 46, 33, 18, o.attackKey.isPressed());
            key(ctx, tr, "R:" + cps(rmb), 38, ky + 46, 33, 18, o.useKey.isPressed());
        }

        // armor (right side, durability %)
        if (M.ARMOR.on) {
            EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
            int ax = w - 22;
            int ay = h / 2 - 36;
            for (EquipmentSlot sl : slots) {
                ItemStack st = mc.player.getEquippedStack(sl);
                if (!st.isEmpty()) {
                    ctx.drawItem(st, ax, ay);
                    if (st.isDamageable()) {
                        int max = st.getMaxDamage();
                        int pct = Math.round(100f * (max - st.getDamage()) / max);
                        String t = pct + "%";
                        int col = pct > 50 ? 0xFF55FF55 : (pct > 20 ? 0xFFFFFF55 : 0xFFFF5555);
                        ctx.drawText(tr, t, ax - 2 - tr.getWidth(t), ay + 4, col, true);
                    }
                }
                ay += 18;
            }
        }

        // potions (bottom-right, grows upward)
        if (M.POTIONS.on) {
            int py = h - 14;
            for (StatusEffectInstance e : mc.player.getStatusEffects()) {
                String name = e.getEffectType().value().getName().getString();
                if (e.getAmplifier() > 0) name += " " + (e.getAmplifier() + 1);
                String time = e.isInfinite() ? "inf" : fmtTime(e.getDuration());
                String t = name + " " + time;
                ctx.drawText(tr, t, w - 4 - tr.getWidth(t), py, WHITE, true);
                py -= 11;
            }
        }

        // target hp (under crosshair, 10 s after last hit)
        if (M.TARGET.on && target != null) {
            if (!target.isAlive() || System.currentTimeMillis() - targetTime > 10000L) {
                target = null;
            } else {
                float hp = target.getHealth();
                float max = Math.max(1f, target.getMaxHealth());
                int tx = w / 2 - 40;
                int ty = h / 2 + 22;
                String name = target.getName().getString();
                ctx.drawText(tr, name, w / 2 - tr.getWidth(name) / 2, ty, WHITE, true);
                ctx.fill(tx, ty + 11, tx + 80, ty + 15, 0xAA000000);
                int fillW = Math.round(80f * clamp(hp / max, 0f, 1f));
                int col = hp / max > 0.5f ? 0xFF55FF55 : (hp / max > 0.25f ? 0xFFFFFF55 : 0xFFFF5555);
                ctx.fill(tx, ty + 11, tx + fillW, ty + 15, col);
                String hpT = String.format(Locale.ROOT, "%.1f", hp);
                ctx.drawText(tr, hpT, w / 2 - tr.getWidth(hpT) / 2, ty + 17, WHITE, true);
            }
        }

        ctx.getMatrices().pop();
    }

    static void key(DrawContext ctx, TextRenderer tr, String label, int x, int y, int bw, int bh, boolean down) {
        ctx.fill(x, y, x + bw, y + bh, down ? 0xB0FFFFFF : 0x70000000);
        int col = down ? 0xFF000000 : WHITE;
        ctx.drawText(tr, label, x + (bw - tr.getWidth(label)) / 2, y + (bh - 8) / 2, col, false);
    }

    static String fmtTime(int ticks) {
        int sec = ticks / 20;
        return String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60);
    }

    // ---------- click gui ----------
    static final class BVScreen extends Screen {
        static final int WIDTH = 300;
        int x0, y0, hgt, rows;

        BVScreen() {
            super(Text.literal("BoxVisual"));
        }

        @Override
        protected void init() {
            rows = (M.values().length + 1) / 2;
            hgt = 30 + rows * 30 + 34;
            x0 = (this.width - WIDTH) / 2;
            y0 = (this.height - hgt) / 2;
        }

        @Override
        public boolean shouldPause() {
            return false;
        }

        @Override
        public void render(DrawContext c, int mx, int my, float delta) {
            c.fill(0, 0, this.width, this.height, 0x80000000);
            c.fill(x0, y0, x0 + WIDTH, y0 + hgt, 0xF00F0F12);
            c.fill(x0, y0, x0 + WIDTH, y0 + 2, ACCENT);
            c.drawText(this.textRenderer, "BoxVisual", x0 + 10, y0 + 10, ACCENT, true);
            String hint = "RShift - close";
            c.drawText(this.textRenderer, hint, x0 + WIDTH - 10 - this.textRenderer.getWidth(hint), y0 + 10, 0xFF888890, false);

            M[] all = M.values();
            for (int i = 0; i < all.length; i++) {
                int cx = x0 + 10 + (i % 2) * 145;
                int cy = y0 + 30 + (i / 2) * 30;
                c.fill(cx, cy, cx + 135, cy + 24, CARD);
                c.drawText(this.textRenderer, all[i].label, cx + 8, cy + 8, WHITE, false);
                int px = cx + 135 - 42;
                int py = cy + 5;
                c.fill(px, py, px + 34, py + 14, all[i].on ? ACCENT : 0xFF3A3A42);
                String t = all[i].on ? "ON" : "OFF";
                c.drawText(this.textRenderer, t, px + 17 - this.textRenderer.getWidth(t) / 2, py + 3, WHITE, false);
            }

            int sy = y0 + 30 + rows * 30 + 2;
            c.drawText(this.textRenderer, "HUD scale", x0 + 10, sy + 6, WHITE, false);
            c.fill(x0 + 100, sy, x0 + 124, sy + 20, CARD);
            c.drawText(this.textRenderer, "-", x0 + 109, sy + 6, WHITE, false);
            String sv = String.format(Locale.ROOT, "%.1f", scale);
            c.drawText(this.textRenderer, sv, x0 + 147 - this.textRenderer.getWidth(sv) / 2, sy + 6, ACCENT, false);
            c.fill(x0 + 170, sy, x0 + 194, sy + 20, CARD);
            c.drawText(this.textRenderer, "+", x0 + 179, sy + 6, WHITE, false);
        }

        static boolean in(double mx, double my, int x, int y, int w, int h) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }

        @Override
        public boolean mouseClicked(double mx, double my, int button) {
            if (button == 0) {
                M[] all = M.values();
                for (int i = 0; i < all.length; i++) {
                    int cx = x0 + 10 + (i % 2) * 145;
                    int cy = y0 + 30 + (i / 2) * 30;
                    if (in(mx, my, cx, cy, 135, 24)) {
                        all[i].on = !all[i].on;
                        save();
                        return true;
                    }
                }
                int sy = y0 + 30 + rows * 30 + 2;
                if (in(mx, my, x0 + 100, sy, 24, 20)) {
                    scale = clamp(Math.round((scale - 0.1f) * 10f) / 10f, 0.5f, 2.0f);
                    save();
                    return true;
                }
                if (in(mx, my, x0 + 170, sy, 24, 20)) {
                    scale = clamp(Math.round((scale + 0.1f) * 10f) / 10f, 0.5f, 2.0f);
                    save();
                    return true;
                }
            }
            return super.mouseClicked(mx, my, button);
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == GLFW.GLFW_KEY_RIGHT_SHIFT) {
                this.close();
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
    }
                  }
              
