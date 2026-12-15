package com.pulse.visuals;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;
import java.util.*;
import java.util.regex.*;
import java.util.stream.StreamSupport;

public class PulseVisualsClient implements ClientModInitializer {

    public static boolean jumpCircles = true, targetEsp = true, hitParticles = true;
    public static boolean targetHud = true, trails = true, chinaHat = true;
    public static boolean trueSight = true, nameTags = true, keystrokes = true;
    public static boolean watermark = true, waypointsEnabled = true, eventParser = true;
    public static boolean autoTarget = false, autoSwapTotem = false;

    public static int colorR = 155, colorG = 60, colorB = 255;
    public static float circleScale = 1.0f, totemHpThreshold = 9.0f;
    public static int targetHudX = -1, targetHudY = -1, keystrokesX = 10, keystrokesY = 120;

    private static KeyBinding openGuiKey, manualSwapKey;
    private static final List<JumpCircle> circlesList = new ArrayList<>();
    private static final List<HitParticle> particlesList = new ArrayList<>();
    private static final List<TrailPoint> trailList = new ArrayList<>();
    private static final List<Waypoint> waypoints = new ArrayList<>();

    private static LivingEntity currentTarget = null;
    private static long lastAttackTime = 0, lastSwapTime = 0;
    private static boolean wasOnGround = true, swappedToTalismanByHp = false;
    private static float animatedHp = 20.0f;

    private static final Pattern COORD_PATTERN = Pattern.compile("(?i)(?:x[:\\s]*)?(-?\\d{1,5})[,\\s]+(?:y[:\\s]*)?(-?\\d{1,3})[,\\s]+(?:z[:\\s]*)?(-?\\d{1,5})");
    @Override
    public void onInitializeClient() {
        KeyBinding.Category cat = KeyBinding.Category.create(Identifier.of("pulsevisuals", "main"));
        openGuiKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.pulsevisuals.gui", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, cat));
        manualSwapKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.pulsevisuals.swap", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G, cat));

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!eventParser || overlay) return;
            String raw = message.getString(), lower = raw.toLowerCase(), ev = null;
            if (lower.contains("мистическ")) ev = "Мистический сундук";
            else if (lower.contains("маяк")) ev = "Маяк убийцы";
            else if (lower.contains("вулкан")) ev = "Вулкан";
            else if (lower.contains("метеорит")) ev = "Метеорит";
            else if (lower.contains("дед мороз") || lower.contains("подарк")) ev = "Ивент";
            else if (lower.contains("координат") || lower.contains("появился на")) ev = "Эвент FT";

            if (ev != null) {
                Matcher m = COORD_PATTERN.matcher(raw);
                if (m.find()) {
                    try {
                        double x = Double.parseDouble(m.group(1)) + 0.5, y = Double.parseDouble(m.group(2)), z = Double.parseDouble(m.group(3)) + 0.5;
                        String name = ev;
                        waypoints.removeIf(w -> w.name.equals(name));
                        waypoints.add(new Waypoint(name, new Vec3d(x, y, z), true, 300_000L));
                        if (MinecraftClient.getInstance().player != null)
                            MinecraftClient.getInstance().player.sendMessage(Text.literal("§d[Pulse] §fЭвент §d" + name + " §fна §7" + (int)x + " " + (int)y + " " + (int)z), false);
                    } catch (NumberFormatException ignored) {}
                }
            }
        });

        ClientSendMessageEvents.ALLOW_CHAT.register(msg -> {
            if (msg.startsWith(".way")) { handleWaypointCommand(msg); return false; }
            return true;
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null || client.world == null) return;
            while (openGuiKey.wasPressed()) client.setScreen(new PulseClickGui());
            while (manualSwapKey.wasPressed()) swapSphereAndTalisman(client, true);

            waypoints.removeIf(Waypoint::isExpired);
            if (autoSwapTotem) handleAutoSwapHp(client);
            if (autoTarget) handleAutoTarget(client);
            else if (currentTarget != null && (System.currentTimeMillis() - lastAttackTime > 4500 || !currentTarget.isAlive())) currentTarget = null;

            Vec3d pos = client.player.getEntityPos();
            if (jumpCircles && wasOnGround && !client.player.isOnGround() && client.player.getVelocity().y > 0) circlesList.add(new JumpCircle(pos));
            wasOnGround = client.player.isOnGround();
            if (trails && client.player.getVelocity().horizontalLengthSquared() > 0.002) trailList.add(new TrailPoint(pos.add(0, 0.15, 0)));
        });

        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClient() && entity instanceof LivingEntity living) {
                if (currentTarget != living) animatedHp = living.getHealth();
                currentTarget = living;
                lastAttackTime = System.currentTimeMillis();
                if (hitParticles) {
                    Vec3d center = living.getEntityPos().add(0, living.getHeight() / 2.0, 0);
                    for (int i = 0; i < 20; i++) particlesList.add(new HitParticle(center));
                }
            }
            return ActionResult.PASS;
        });

        HudRenderCallback.EVENT.register(this::renderAllSafely);
    }
    private boolean isSphere(ItemStack st) {
        if (st.isEmpty()) return false;
        String n = st.getName().getString().toLowerCase();
        return n.contains("сфер") || (st.isOf(Items.PLAYER_HEAD) && !n.contains("талисман"));
    }

    private boolean isTalisman(ItemStack st) {
        if (st.isEmpty()) return false;
        String n = st.getName().getString().toLowerCase();
        return n.contains("талисман") || st.isOf(Items.TOTEM_OF_UNDYING);
    }

    private void swapSphereAndTalisman(MinecraftClient client, boolean notify) {
        if (client.player == null || client.interactionManager == null || client.currentScreen != null) return;
        if (System.currentTimeMillis() - lastSwapTime < 200) return;

        ItemStack offhand = client.player.getOffHandStack();
        boolean holdingSphere = isSphere(offhand);
        int targetSlot = -1;

        for (int i = 0; i < 36; i++) {
            ItemStack st = client.player.getInventory().getStack(i);
            if (holdingSphere && isTalisman(st)) { targetSlot = (i < 9) ? (i + 36) : i; break; }
            if (!holdingSphere && isSphere(st)) { targetSlot = (i < 9) ? (i + 36) : i; break; }
        }
        if (targetSlot == -1) {
            for (int i = 0; i < 36; i++) {
                ItemStack st = client.player.getInventory().getStack(i);
                if (isTalisman(st) || isSphere(st)) { targetSlot = (i < 9) ? (i + 36) : i; break; }
            }
        }

        if (targetSlot != -1) {
            int syncId = client.player.playerScreenHandler.syncId;
            client.interactionManager.clickSlot(syncId, targetSlot, 0, SlotActionType.PICKUP, client.player);
            client.interactionManager.clickSlot(syncId, 45, 0, SlotActionType.PICKUP, client.player);
            client.interactionManager.clickSlot(syncId, targetSlot, 0, SlotActionType.PICKUP, client.player);
            lastSwapTime = System.currentTimeMillis();
            if (notify) client.player.sendMessage(Text.literal("§d[Pulse] §fВ руке: " + client.player.getOffHandStack().getName().getString()), true);
        }
    }

    private void handleAutoSwapHp(MinecraftClient client) {
        if (client.player == null) return;
        float hp = client.player.getHealth();
        ItemStack off = client.player.getOffHandStack();
        if (hp <= totemHpThreshold && isSphere(off)) {
            swapSphereAndTalisman(client, false);
            swappedToTalismanByHp = true;
        } else if (swappedToTalismanByHp && hp >= totemHpThreshold + 4.0f && isTalisman(off)) {
            swapSphereAndTalisman(client, false);
            swappedToTalismanByHp = false;
        }
    }

    private void handleWaypointCommand(String cmd) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;
        String[] args = cmd.split(" ");
        if (args.length >= 3 && args[1].equalsIgnoreCase("add")) {
            String name = cmd.substring(9).trim();
            waypoints.removeIf(w -> w.name.equalsIgnoreCase(name));
            waypoints.add(new Waypoint(name, client.player.getEntityPos(), false, 0));
            client.player.sendMessage(Text.literal("§d[Pulse] §fМетка §d" + name + " §fдобавлена."), false);
        } else if (args.length >= 3 && args[1].equalsIgnoreCase("del")) {
            waypoints.removeIf(w -> w.name.equalsIgnoreCase(cmd.substring(9).trim()));
            client.player.sendMessage(Text.literal("§d[Pulse] §fМетка удалена."), false);
        } else if (args.length == 2 && args[1].equalsIgnoreCase("clear")) {
            waypoints.clear();
            client.player.sendMessage(Text.literal("§d[Pulse] §fМетки очищены."), false);
        }
    }

    private void handleAutoTarget(MinecraftClient client) {
        LivingEntity nearest = StreamSupport.stream(client.world.getEntities().spliterator(), false)
                .filter(e -> e instanceof LivingEntity && e != client.player && e.isAlive())
                .map(e -> (LivingEntity) e).filter(e -> client.player.distanceTo(e) <= 4.2)
                .min(Comparator.comparingDouble(e -> client.player.distanceTo(e))).orElse(null);

        if (nearest != null) {
            if (currentTarget != nearest) animatedHp = nearest.getHealth();
            currentTarget = nearest; lastAttackTime = System.currentTimeMillis();
            Vec3d eyes = client.player.getEyePos(), tp = nearest.getEntityPos().add(0, nearest.getHeight() * 0.65, 0);
            double dx = tp.x - eyes.x, dy = tp.y - eyes.y, dz = tp.z - eyes.z;
            float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
            client.player.setYaw(MathHelper.lerpAngleDegrees(0.25f, client.player.getYaw(), yaw));
            client.player.setPitch(MathHelper.lerp(0.25f, client.player.getPitch(), pitch));
        } else if (currentTarget != null && client.player.distanceTo(currentTarget) > 4.2) currentTarget = null;
    }

    public static int getAccentColor(int alpha) { return (alpha << 24) | (colorR << 16) | (colorG << 8) | colorB; }

    private Vec3d worldToScreen(MinecraftClient client, Vec3d worldPos) {
        Camera cam = client.gameRenderer.getCamera();
        Vec3d rel = worldPos.subtract(cam.getCameraPos());
        Quaternionf rot = new Quaternionf(cam.getRotation()).conjugate();
        Vector3f v = new Vector3f((float) rel.x, (float) rel.y, (float) rel.z);
        rot.transform(v);
        if (v.z >= -0.05f) return null;
        int sw = client.getWindow().getScaledWidth(), sh = client.getWindow().getScaledHeight();
        float scale = (float) (sh / (2.0 * Math.tan(Math.toRadians(client.options.getFov().getValue() / 2.0))));
        return new Vec3d((sw / 2.0f) + (v.x / -v.z) * scale, (sh / 2.0f) - (v.y / -v.z) * scale, -v.z);
    }

    private void drawLine2D(DrawContext ctx, float x1, float y1, float x2, float y2, int color) {
        float dx = x2 - x1, dy = y2 - y1;
        int steps = (int) Math.max(Math.abs(dx), Math.abs(dy));
        if (steps <= 0 || steps > 1200) return;
        float xInc = dx / steps, yInc = dy / steps, x = x1, y = y1;
        for (int i = 0; i <= steps; i++) { ctx.fill((int) x, (int) y, (int) x + 2, (int) y + 2, color); x += xInc; y += yInc; }
    }
    private void renderAllSafely(DrawContext ctx, RenderTickCounter tickCounter) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) return;
        try {
            float td = tickCounter.getTickProgress(true);
            int sw = client.getWindow().getScaledWidth(), sh = client.getWindow().getScaledHeight();

            if (jumpCircles) {
                Iterator<JumpCircle> it = circlesList.iterator();
                while (it.hasNext()) {
                    JumpCircle c = it.next();
                    float p = c.getProgress();
                    if (p >= 1.0f) { it.remove(); continue; }
                    int a = (int) ((1.0f - p) * 230);
                    float r = (0.3f + p * 1.5f) * circleScale;
                    drawWorldRing(ctx, client, c.pos, r, getAccentColor(a));
                    drawWorldRing(ctx, client, c.pos, r * 0.7f, getAccentColor(a / 2));
                }
            }

            if (targetEsp && currentTarget != null && currentTarget.isAlive()) {
                double t = System.currentTimeMillis() / 280.0, h = currentTarget.getHeight();
                Vec3d tp = currentTarget.getLerpedPos(td);
                drawWorldRing(ctx, client, tp.add(0, (Math.sin(t) * 0.5 + 0.5) * h, 0), 0.72f, getAccentColor(240));
                drawWorldRing(ctx, client, tp.add(0, (Math.cos(t) * 0.5 + 0.5) * h, 0), 0.72f, getAccentColor(140));
            }

            if (trails && trailList.size() > 1) {
                trailList.removeIf(p -> p.getProgress() >= 1.0f);
                for (int i = 0; i < trailList.size() - 1; i++) {
                    TrailPoint p1 = trailList.get(i), p2 = trailList.get(i + 1);
                    Vec3d s1 = worldToScreen(client, p1.pos), s2 = worldToScreen(client, p2.pos);
                    if (s1 != null && s2 != null) drawLine2D(ctx, (float) s1.x, (float) s1.y, (float) s2.x, (float) s2.y, getAccentColor((int) ((1f - p1.getProgress()) * 220)));
                }
            }

            if (chinaHat && !client.options.getPerspective().isFirstPerson()) {
                drawWorldRing(ctx, client, client.player.getLerpedPos(td).add(0, client.player.getHeight() + 0.08, 0), 0.55f, getAccentColor(230));
            }

            if (hitParticles) {
                Iterator<HitParticle> it = particlesList.iterator();
                while (it.hasNext()) {
                    HitParticle p = it.next();
                    if (!p.update()) { it.remove(); continue; }
                    Vec3d sp = worldToScreen(client, p.pos);
                    if (sp != null) ctx.fill((int) sp.x - 2, (int) sp.y - 2, (int) sp.x + 2, (int) sp.y + 2, getAccentColor((int) (p.alpha * 255)));
                }
            }

            for (PlayerEntity p : client.world.getPlayers()) {
                if (p == client.player || !p.isAlive()) continue;
                Vec3d lp = p.getLerpedPos(td);
                if (trueSight && p.isInvisible()) {
                    Vec3d bot = worldToScreen(client, lp), top = worldToScreen(client, lp.add(0, p.getHeight(), 0));
                    if (bot != null && top != null) {
                        int h = (int) Math.abs(bot.y - top.y), w = h / 2;
                        drawNeonBorder(ctx, (int) top.x - w / 2, (int) top.y, w, h, getAccentColor(240));
                    }
                }
                if (nameTags) {
                    Vec3d tp = worldToScreen(client, lp.add(0, p.getHeight() + 0.35, 0));
                    if (tp != null) {
                        String tag = String.format("%s §d%.1f❤ §7[%dm]", p.getName().getString(), p.getHealth(), (int) client.player.distanceTo(p));
                        int tw = client.textRenderer.getWidth(tag), tx = (int) tp.x - tw / 2, ty = (int) tp.y - 10;
                        ctx.fill(tx - 3, ty - 2, tx + tw + 3, ty + 10, 0xAA0D0916);
                        drawNeonBorder(ctx, tx - 3, ty - 2, tw + 6, 12, getAccentColor(180));
                        ctx.drawTextWithShadow(client.textRenderer, tag, tx, ty, 0xFFFFFFFF);
                    }
                }
            }

            if (waypointsEnabled) {
                for (Waypoint wp : waypoints) {
                    Vec3d sp = worldToScreen(client, wp.pos.add(0, 1.5, 0));
                    if (sp != null) {
                        int dist = (int) client.player.getEntityPos().distanceTo(wp.pos);
                        String txt = wp.isEvent ? String.format("§c★ %s §f(%dm) §e[%ds]", wp.name, dist, wp.getRemainingSeconds()) : String.format("§d◆ %s §f(%dm)", wp.name, dist);
                        int tw = client.textRenderer.getWidth(txt), tx = (int) sp.x - tw / 2, ty = (int) sp.y;
                        ctx.fill(tx - 4, ty - 2, tx + tw + 4, ty + 11, 0xCC0D0916);
                        drawNeonBorder(ctx, tx - 4, ty - 2, tw + 8, 13, wp.isEvent ? 0xFFFF4444 : getAccentColor(240));
                        ctx.drawTextWithShadow(client.textRenderer, txt, tx, ty, 0xFFFFFFFF);
                    }
                }
            }

            if (watermark) {
                String wm = String.format("§lPULSE VISUALS §r§7| %d FPS | %s", client.getCurrentFps(), client.player.getName().getString());
                int w = client.textRenderer.getWidth(wm) + 12;
                ctx.fill(8, 8, 8 + w, 24, 0xCC0D0916);
                drawNeonBorder(ctx, 8, 8, w, 16, getAccentColor(255));
                ctx.drawTextWithShadow(client.textRenderer, wm, 14, 12, 0xFFFFFFFF);
            }

            if (keystrokes) {
                drawKey(ctx, client, "W", keystrokesX + 22, keystrokesY, client.options.forwardKey.isPressed());
                drawKey(ctx, client, "A", keystrokesX, keystrokesY + 22, client.options.leftKey.isPressed());
                drawKey(ctx, client, "S", keystrokesX + 22, keystrokesY + 22, client.options.backKey.isPressed());
                drawKey(ctx, client, "D", keystrokesX + 44, keystrokesY + 22, client.options.rightKey.isPressed());
            }

            if (targetHud && ((currentTarget != null && currentTarget.isAlive()) || client.currentScreen instanceof PulseClickGui)) {
                LivingEntity disp = (currentTarget != null && currentTarget.isAlive()) ? currentTarget : client.player;
                if (targetHudX == -1) { targetHudX = sw / 2 + 20; targetHudY = sh / 2 - 22; }
                int bw = 150, bh = 44;
                animatedHp = MathHelper.lerp(0.15f, animatedHp, disp.getHealth());
                float ratio = MathHelper.clamp(animatedHp / disp.getMaxHealth(), 0f, 1f);
                ctx.fill(targetHudX, targetHudY, targetHudX + bw, targetHudY + bh, 0xCC0D0916);
                drawNeonBorder(ctx, targetHudX, targetHudY, bw, bh, getAccentColor(255));
                ctx.drawTextWithShadow(client.textRenderer, String.format("%s §7(%.1fm)", disp.getName().getString(), client.player.distanceTo(disp)), targetHudX + 7, targetHudY + 6, 0xFFFFFFFF);
                ctx.fill(targetHudX + 7, targetHudY + 22, targetHudX + bw - 7, targetHudY + 35, 0xFF1D152E);
                ctx.fill(targetHudX + 7, targetHudY + 22, targetHudX + 7 + (int) ((bw - 14) * ratio), targetHudY + 35, getAccentColor(255));
                String hpStr = String.format("%.1f / %.0f HP", disp.getHealth(), disp.getMaxHealth());
                ctx.drawTextWithShadow(client.textRenderer, hpStr, targetHudX + (bw - client.textRenderer.getWidth(hpStr)) / 2, targetHudY + 24, 0xFFFFFFFF);
            }
        } catch (Exception ignored) {}
    }

    private void drawWorldRing(DrawContext ctx, MinecraftClient client, Vec3d center, float radius, int color) {
        Vec3d prev = null;
        for (int i = 0; i <= 32; i++) {
            double ang = 2 * Math.PI * i / 32;
            Vec3d pt = worldToScreen(client, center.add(Math.cos(ang) * radius, 0.04, Math.sin(ang) * radius));
            if (pt != null && prev != null) drawLine2D(ctx, (float) prev.x, (float) prev.y, (float) pt.x, (float) pt.y, color);
            prev = pt;
        }
    }

    private void drawKey(DrawContext ctx, MinecraftClient client, String label, int x, int y, boolean pressed) {
        ctx.fill(x, y, x + 20, y + 20, pressed ? getAccentColor(200) : 0xAA0D0916);
        drawNeonBorder(ctx, x, y, 20, 20, getAccentColor(200));
        ctx.drawCenteredTextWithShadow(client.textRenderer, label, x + 10, y + 6, 0xFFFFFFFF);
    }

    private static void drawNeonBorder(DrawContext ctx, int x, int y, int w, int h, int col) {
        ctx.fill(x, y, x + w, y + 1, col);
        ctx.fill(x, y + h - 1, x + w, y + h, col);
        ctx.fill(x, y, x + 1, y + h, col);
        ctx.fill(x + w - 1, y, x + w, y + h, col);
    }

    private static class PulseClickGui extends Screen {
        private int activeTab = 0;
        private boolean dragHud = false, dragKeys = false;
        private int dragX, dragY;

        protected PulseClickGui() { super(Text.literal("Pulse Customizer")); }

        @Override
        public void render(DrawContext ctx, int mx, int my, float delta) {
            int pw = 230, ph = 275, px = (this.width - pw) / 2, py = (this.height - ph) / 2;
            ctx.fill(px, py, px + pw, py + ph, 0xEB0E0A18);
            drawNeonBorder(ctx, px, py, pw, ph, getAccentColor(255));
            ctx.fill(px, py, px + pw, py + 24, getAccentColor(190));
            ctx.drawCenteredTextWithShadow(this.textRenderer, "§lPULSE VISUALS §r§7CUSTOMIZER", px + pw / 2, py + 8, 0xFFFFFFFF);

            String[] tabs = {"Визуалы", "FT & Свап", "Цвет и Размер"};
            int tw = (pw - 20) / 3;
            for (int i = 0; i < 3; i++) {
                int tx = px + 10 + i * tw;
                ctx.fill(tx, py + 28, tx + tw - 2, py + 46, activeTab == i ? getAccentColor(210) : 0xFF1A1426);
                ctx.drawCenteredTextWithShadow(this.textRenderer, tabs[i], tx + tw / 2, py + 33, 0xFFFFFFFF);
            }

            int x = px + 10, bw = pw - 20;
            if (activeTab == 0) {
                drawToggle(ctx, "Jump Circles", jumpCircles, x, py + 52, bw, mx, my);
                drawToggle(ctx, "Target ESP", targetEsp, x, py + 75, bw, mx, my);
                drawToggle(ctx, "Hit Particles", hitParticles, x, py + 98, bw, mx, my);
                drawToggle(ctx, "Trails (Шлейф)", trails, x, py + 121, bw, mx, my);
                drawToggle(ctx, "China Hat (Нимб)", chinaHat, x, py + 144, bw, mx, my);
                drawToggle(ctx, "True Sight (Невидимки)", trueSight, x, py + 167, bw, mx, my);
                drawToggle(ctx, "NameTags (Ники/HP)", nameTags, x, py + 190, bw, mx, my);
                drawToggle(ctx, "Target HUD & Keys", targetHud, x, py + 213, bw, mx, my);
                drawToggle(ctx, "Watermark (Инфо-бар)", watermark, x, py + 236, bw, mx, my);
            } else if (activeTab == 1) {
                drawToggle(ctx, "Waypoints (Метки 3D)", waypointsEnabled, x, py + 52, bw, mx, my);
                drawToggle(ctx, "FT Event Parser (Чат)", eventParser, x, py + 75, bw, mx, my);
                drawToggle(ctx, "Auto Target (Наводка)", autoTarget, x, py + 98, bw, mx, my);
                drawToggle(ctx, "Auto Swap Сфера/Талисман", autoSwapTotem, x, py + 121, bw, mx, my);
                ctx.drawTextWithShadow(this.textRenderer, "§7Клавиша [G]: Свап Сфера <-> Талисман", x, py + 150, 0xFFBBBBBB);
                ctx.drawTextWithShadow(this.textRenderer, "§7Чат: .way add <имя> | .way clear", x, py + 165, 0xFFBBBBBB);
            } else {
                drawSlider(ctx, "Красный (R): " + colorR, colorR / 255f, x, py + 55, bw);
                drawSlider(ctx, "Зеленый (G): " + colorG, colorG / 255f, x, py + 88, bw);
                drawSlider(ctx, "Синий (B): " + colorB, colorB / 255f, x, py + 121, bw);
                drawSlider(ctx, String.format("Размер кругов: %.1fx", circleScale), (circleScale - 0.5f) / 1.5f, x, py + 154, bw);
                drawSlider(ctx, String.format("HP для авто-свапа: %.0f", totemHpThreshold), totemHpThreshold / 20f, x, py + 187, bw);
                drawToggle(ctx, "Пресет: Оригинал Pulse", false, x, py + 220, bw, mx, my);
                drawToggle(ctx, "Пресет: Неон Аквамарин", false, x, py + 243, bw, mx, my);
            }
            super.render(ctx, mx, my, delta);
        }

        private void drawToggle(DrawContext ctx, String t, boolean on, int x, int y, int w, int mx, int my) {
            boolean h = mx >= x && mx <= x + w && my >= y && my <= y + 19;
            ctx.fill(x, y, x + w, y + 19, on ? getAccentColor(h ? 210 : 150) : (h ? 0xFF282038 : 0xFF1A1426));
            ctx.drawTextWithShadow(this.textRenderer, t, x + 7, y + 5, on ? 0xFFFFFFFF : 0xFFBBBBBB);
        }

        private void drawSlider(DrawContext ctx, String l, float pct, int x, int y, int w) {
            pct = MathHelper.clamp(pct, 0f, 1f);
            ctx.fill(x, y, x + w, y + 22, 0xFF1A1426);
            ctx.fill(x, y, x + (int) (w * pct), y + 22, getAccentColor(170));
            drawNeonBorder(ctx, x, y, w, 22, getAccentColor(200));
            ctx.drawTextWithShadow(this.textRenderer, l, x + 7, y + 7, 0xFFFFFFFF);
        }

        @Override
        public boolean mouseClicked(Click click, boolean doubled) {
            double mx = click.x(), my = click.y();
            int pw = 230, ph = 275, px = (this.width - pw) / 2, py = (this.height - ph) / 2, x = px + 10, bw = pw - 20;
            if (targetHud && mx >= targetHudX && mx <= targetHudX + 150 && my >= targetHudY && my <= targetHudY + 44) {
                dragHud = true; dragX = (int) mx - targetHudX; dragY = (int) my - targetHudY; return true;
            }
            if (keystrokes && mx >= keystrokesX && mx <= keystrokesX + 64 && my >= keystrokesY && my <= keystrokesY + 42) {
                dragKeys = true; dragX = (int) mx - keystrokesX; dragY = (int) my - keystrokesY; return true;
            }
            int tw = (pw - 20) / 3;
            if (my >= py + 28 && my <= py + 46) {
                for (int i = 0; i < 3; i++) if (mx >= px + 10 + i * tw && mx <= px + 10 + (i + 1) * tw) activeTab = i;
            }
            if (mx >= x && mx <= x + bw) {
                if (activeTab == 0) {
                    if (my >= py + 52 && my <= py + 71) jumpCircles = !jumpCircles;
                    else if (my >= py + 75 && my <= py + 94) targetEsp = !targetEsp;
                    else if (my >= py + 98 && my <= py + 117) hitParticles = !hitParticles;
                    else if (my >= py + 121 && my <= py + 140) trails = !trails;
                    else if (my >= py + 144 && my <= py + 163) chinaHat = !chinaHat;
                    else if (my >= py + 167 && my <= py + 186) trueSight = !trueSight;
                    else if (my >= py + 190 && my <= py + 209) nameTags = !nameTags;
                    else if (my >= py + 213 && my <= py + 232) { targetHud = !targetHud; keystrokes = targetHud; }
                    else if (my >= py + 236 && my <= py + 255) watermark = !watermark;
                } else if (activeTab == 1) {
                    if (my >= py + 52 && my <= py + 71) waypointsEnabled = !waypointsEnabled;
                    else if (my >= py + 75 && my <= py + 94) eventParser = !eventParser;
                    else if (my >= py + 98 && my <= py + 117) autoTarget = !autoTarget;
                    else if (my >= py + 121 && my <= py + 140) autoSwapTotem = !autoSwapTotem;
                } else if (activeTab == 2) {
                    updateSliders(mx, my, x, py, bw);
                    if (my >= py + 220 && my <= py + 239) { colorR = 155; colorG = 60; colorB = 255; }
                    else if (my >= py + 243 && my <= py + 262) { colorR = 35; colorG = 215; colorB = 255; }
                }
            }
            return super.mouseClicked(click, doubled);
        }

        @Override
        public boolean mouseDragged(Click click, double ox, double oy) {
            double mx = click.x(), my = click.y();
            if (dragHud) { targetHudX = (int) mx - dragX; targetHudY = (int) my - dragY; return true; }
            if (dragKeys) { keystrokesX = (int) mx - dragX; keystrokesY = (int) my - dragY; return true; }
            if (activeTab == 2) {
                int pw = 230, ph = 275;
                updateSliders(mx, my, (this.width - pw) / 2 + 10, (this.height - ph) / 2, pw - 20);
            }
            return super.mouseDragged(click, ox, oy);
        }

        @Override
        public boolean mouseReleased(Click click) { dragHud = false; dragKeys = false; return super.mouseReleased(click); }

        private void updateSliders(double mx, double my, int x, int py, int bw) {
            float pct = MathHelper.clamp((float) ((mx - x) / bw), 0f, 1f);
            if (my >= py + 55 && my <= py + 77) colorR = (int) (pct * 255);
            else if (my >= py + 88 && my <= py + 110) colorG = (int) (pct * 255);
            else if (my >= py + 121 && my <= py + 143) colorB = (int) (pct * 255);
            else if (my >= py + 154 && my <= py + 176) circleScale = 0.5f + pct * 1.5f;
            else if (my >= py + 187 && my <= py + 209) totemHpThreshold = Math.max(2f, pct * 20f);
        }

        @Override
        public boolean shouldPause() { return false; }
    }

    private static class Waypoint {
        final String name; final Vec3d pos; final boolean isEvent; final long expireAt;
        Waypoint(String n, Vec3d p, boolean e, long dur) { name = n; pos = p; isEvent = e; expireAt = dur > 0 ? System.currentTimeMillis() + dur : 0; }
        boolean isExpired() { return isEvent && expireAt > 0 && System.currentTimeMillis() > expireAt; }
        long getRemainingSeconds() { return Math.max(0, (expireAt - System.currentTimeMillis()) / 1000); }
    }

    private static class JumpCircle {
        final Vec3d pos; final long spawn = System.currentTimeMillis();
        JumpCircle(Vec3d p) { pos = p; }
        float getProgress() { return (System.currentTimeMillis() - spawn) / 850.0f; }
    }

    private static class TrailPoint {
        final Vec3d pos; final long spawn = System.currentTimeMillis();
        TrailPoint(Vec3d p) { pos = p; }
        float getProgress() { return (System.currentTimeMillis() - spawn) / 450.0f; }
    }

    private static class HitParticle {
        Vec3d pos, vel; float alpha = 1.0f;
        HitParticle(Vec3d p) { pos = p; vel = new Vec3d((Math.random() - 0.5) * 0.14, Math.random() * 0.12, (Math.random() - 0.5) * 0.14); }
        boolean update() { pos = pos.add(vel); vel = vel.multiply(0.94).add(0, -0.004, 0); alpha -= 0.025f; return alpha > 0; }
    }
}

