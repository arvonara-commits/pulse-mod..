package com.pulse.visuals;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.*;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;

public class PulseVisualsClient implements ClientModInitializer {

    public static boolean jumpCirclesEnabled = true;
    public static boolean targetEspEnabled = true;
    public static boolean hitParticlesEnabled = true;
    public static boolean targetHudEnabled = true;
    public static boolean trailsEnabled = true;
    public static boolean chinaHatEnabled = true;
    public static boolean trueSightEnabled = true;
    public static boolean waypointsEnabled = true;
    public static boolean eventParserEnabled = true;
    public static boolean autoTargetEnabled = false;
    public static boolean autoSwapTotemEnabled = false;

    public static int themeIndex = 0;

    private static KeyBinding openGuiKey;
    private static final List<JumpCircle> jumpCircles = new ArrayList<>();
    private static final List<HitParticle> hitParticles = new ArrayList<>();
    private static final List<TrailPoint> trailPoints = new ArrayList<>();
    private static final List<Waypoint> waypoints = new ArrayList<>();

    private static LivingEntity currentTarget = null;
    private static long lastAttackTime = 0;
    private static boolean wasOnGround = true;
    private static float animatedHp = 20.0f;
    private static long lastSwapTime = 0;

    private static final Pattern COORD_PATTERN = Pattern.compile("(?i)(?:x[:\\s]*)?(-?\\d{1,5})[,\\s]+(?:y[:\\s]*)?(-?\\d{1,3})[,\\s]+(?:z[:\\s]*)?(-?\\d{1,5})");

    @Override
    public void onInitializeClient() {
        openGuiKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.pulsevisuals.gui",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_RIGHT_SHIFT,
                "category.pulsevisuals"
        ));

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!eventParserEnabled || overlay) return;
            String raw = message.getString();
            String lower = raw.toLowerCase();

            String eventName = null;
            if (lower.contains("мистическ")) eventName = "Мистический сундук";
            else if (lower.contains("маяк")) eventName = "Маяк убийцы";
            else if (lower.contains("вулкан")) eventName = "Вулкан";
            else if (lower.contains("метеорит")) eventName = "Метеорит";
            else if (lower.contains("дед мороз") || lower.contains("подарк")) eventName = "Ивент";
            else if (lower.contains("координат") || lower.contains("появился на")) eventName = "Эвент FT";

            if (eventName != null) {
                Matcher m = COORD_PATTERN.matcher(raw);
                if (m.find()) {
                    try {
                        double x = Double.parseDouble(m.group(1)) + 0.5;
                        double y = Double.parseDouble(m.group(2));
                        double z = Double.parseDouble(m.group(3)) + 0.5;

                        String finalName = eventName;
                        waypoints.removeIf(w -> w.name.equals(finalName));
                        waypoints.add(new Waypoint(finalName, new Vec3d(x, y, z), true, 300_000L));

                        MinecraftClient client = MinecraftClient.getInstance();
                        if (client.player != null) {
                            client.player.sendMessage(Text.literal("§d[Pulse] §fМетка эвента §d" + finalName + " §fсоздана: §7" + (int)x + " " + (int)y + " " + (int)z), false);
                        }
                    } catch (NumberFormatException ignored) {}
                }
            }
        });

        ClientSendMessageEvents.ALLOW_CHAT.register(message -> {
            if (message.startsWith(".way")) {
                handleWaypointCommand(message);
                return false;
            }
            return true;
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null || client.world == null) return;

            while (openGuiKey.wasPressed()) {
                client.setScreen(new PulseClickGui());
            }

            waypoints.removeIf(Waypoint::isExpired);

            if (autoSwapTotemEnabled) handleAutoTotem(client);

            if (autoTargetEnabled) {
                handleAutoTarget(client);
            } else if (currentTarget != null && (System.currentTimeMillis() - lastAttackTime > 4500 || !currentTarget.isAlive())) {
                currentTarget = null;
            }

            if (jumpCirclesEnabled && wasOnGround && !client.player.isOnGround() && client.player.getVelocity().y > 0) {
                jumpCircles.add(new JumpCircle(client.player.getPos()));
            }
            wasOnGround = client.player.isOnGround();

            if (trailsEnabled && client.player.getVelocity().horizontalLengthSquared() > 0.002) {
                trailPoints.add(new TrailPoint(client.player.getPos().add(0, 0.1, 0)));
            }
        });

        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClient && entity instanceof LivingEntity living) {
                if (currentTarget != living) animatedHp = living.getHealth();
                currentTarget = living;
                lastAttackTime = System.currentTimeMillis();

                if (hitParticlesEnabled) {
                    for (int i = 0; i < 24; i++) {
                        hitParticles.add(new HitParticle(living.getPos().add(0, living.getHeight() / 2.0, 0)));
                    }
                }
            }
            return ActionResult.PASS;
        });

        WorldRenderEvents.AFTER_TRANSLUCENT.register(this::renderWorldVisuals);
        HudRenderCallback.EVENT.register(this::renderHud);
    }

    private void handleWaypointCommand(String cmd) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;

        String[] args = cmd.split(" ");
        if (args.length >= 3 && args[1].equalsIgnoreCase("add")) {
            String name = cmd.substring(9).trim();
            Vec3d pos = client.player.getPos();
            waypoints.removeIf(w -> w.name.equalsIgnoreCase(name));
            waypoints.add(new Waypoint(name, pos, false, 0));
            client.player.sendMessage(Text.literal("§d[Pulse] §fМетка §d" + name + " §fдобавлена."), false);
        } else if (args.length >= 3 && args[1].equalsIgnoreCase("del")) {
            String name = cmd.substring(9).trim();
            boolean removed = waypoints.removeIf(w -> w.name.equalsIgnoreCase(name));
            client.player.sendMessage(Text.literal(removed ? "§d[Pulse] §fМетка удалена." : "§d[Pulse] §cМетка не найдена."), false);
        } else if (args.length == 2 && args[1].equalsIgnoreCase("clear")) {
            waypoints.clear();
            client.player.sendMessage(Text.literal("§d[Pulse] §fВсе метки очищены."), false);
        } else {
            client.player.sendMessage(Text.literal("§d[Pulse] §7Команды: .way add <имя> | .way del <имя> | .way clear"), false);
        }
    }

    private void handleAutoTarget(MinecraftClient client) {
        double maxRange = 4.2;
        LivingEntity nearest = StreamSupport.stream(client.world.getEntities().spliterator(), false)
                .filter(e -> e instanceof LivingEntity && e != client.player && e.isAlive())
                .map(e -> (LivingEntity) e)
                .filter(e -> client.player.distanceTo(e) <= maxRange)
                .min(Comparator.comparingDouble(e -> client.player.distanceTo(e)))
                .orElse(null);

        if (nearest != null) {
            if (currentTarget != nearest) animatedHp = nearest.getHealth();
            currentTarget = nearest;
            lastAttackTime = System.currentTimeMillis();

            Vec3d eyesPos = client.player.getEyePos();
            Vec3d targetPos = nearest.getPos().add(0, nearest.getHeight() * 0.65, 0);
            double diffX = targetPos.x - eyesPos.x;
            double diffY = targetPos.y - eyesPos.y;
            double diffZ = targetPos.z - eyesPos.z;
            double diffXZ = Math.sqrt(diffX * diffX + diffZ * diffZ);

            float targetYaw = (float) Math.toDegrees(Math.atan2(diffZ, diffX)) - 90.0f;
            float targetPitch = (float) -Math.toDegrees(Math.atan2(diffY, diffXZ));
            client.player.setYaw(MathHelper.lerpAngleDegrees(0.25f, client.player.getYaw(), targetYaw));
            client.player.setPitch(MathHelper.lerp(0.25f, client.player.getPitch(), targetPitch));
        } else if (currentTarget != null && client.player.distanceTo(currentTarget) > maxRange) {
            currentTarget = null;
        }
    }

    private void handleAutoTotem(MinecraftClient client) {
        if (client.interactionManager == null || client.currentScreen != null) return;
        if (System.currentTimeMillis() - lastSwapTime < 250) return;

        if (client.player.getHealth() <= 8.0f && !client.player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
            int totemSlot = -1;
            for (int i = 0; i < 36; i++) {
                if (client.player.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) {
                    totemSlot = (i < 9) ? (i + 36) : i;
                    break;
                }
            }
            if (totemSlot != -1) {
                int syncId = client.player.playerScreenHandler.syncId;
                client.interactionManager.clickSlot(syncId, totemSlot, 0, SlotActionType.PICKUP, client.player);
                client.interactionManager.clickSlot(syncId, 45, 0, SlotActionType.PICKUP, client.player);
                client.interactionManager.clickSlot(syncId, totemSlot, 0, SlotActionType.PICKUP, client.player);
                lastSwapTime = System.currentTimeMillis();
            }
        }
    }

    public static Color getThemeColor(float alpha) {
        return switch (themeIndex) {
            case 1 -> new Color(1.0f, 0.22f, 0.58f, alpha);
            case 2 -> new Color(0.15f, 0.85f, 1.0f, alpha);
            default -> new Color(0.61f, 0.24f, 1.0f, alpha);
        };
    }

    public static int getThemeHex(int alpha) {
        Color c = getThemeColor(1.0f);
        return (alpha << 24) | (c.getRed() << 16) | (c.getGreen() << 8) | c.getBlue();
    }

    private void renderWorldVisuals(WorldRenderContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) return;

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        float tickDelta = context.tickCounter().getTickDelta(true);

        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);

        if (waypointsEnabled) {
            for (Waypoint wp : waypoints) {
                drawBeaconBeam(matrices, wp.pos, wp.isEvent);
                drawNeonRing(matrices, wp.pos, 0.85f, 0.9f);
            }
        }
        if (trueSightEnabled) {
            for (PlayerEntity player : client.world.getPlayers()) {
                if (player != client.player && player.isAlive() && player.isInvisible()) {
                    Vec3d lerpedPos = player.getLerpedPos(tickDelta);
                    Box box = player.getBoundingBox().offset(lerpedPos.subtract(player.getPos()));
                    drawInvisibleBox(matrices, box);
                }
            }
        }

        if (trailsEnabled && trailPoints.size() > 1) {
            trailPoints.removeIf(p -> p.getProgress() >= 1.0f);
            drawTrailRibbon(matrices);
        }

        if (chinaHatEnabled && !client.options.getPerspective().isFirstPerson()) {
            Vec3d headPos = client.player.getLerpedPos(tickDelta).add(0, client.player.getHeight() + 0.08, 0);
            drawChinaHat(matrices, headPos);
        }

        if (jumpCirclesEnabled) {
            Iterator<JumpCircle> circleIt = jumpCircles.iterator();
            while (circleIt.hasNext()) {
                JumpCircle circle = circleIt.next();
                float progress = circle.getProgress();
                if (progress >= 1.0f) {
                    circleIt.remove();
                    continue;
                }
                float alpha = (1.0f - progress) * 0.9f;
                drawNeonRing(matrices, circle.pos, 0.25f + progress * 1.6f, alpha);
                drawNeonRing(matrices, circle.pos, 0.15f + progress * 1.1f, alpha * 0.6f);
            }
        }

        if (targetEspEnabled && currentTarget != null && currentTarget.isAlive()) {
            double time = System.currentTimeMillis() / 280.0;
            double h = currentTarget.getHeight();
            Vec3d targetPos = currentTarget.getLerpedPos(tickDelta);
            drawNeonRing(matrices, targetPos.add(0, (Math.sin(time) * 0.5 + 0.5) * h, 0), 0.72f, 0.9f);
            drawNeonRing(matrices, targetPos.add(0, (Math.cos(time) * 0.5 + 0.5) * h, 0), 0.72f, 0.5f);
        }

        if (hitParticlesEnabled) {
            Iterator<HitParticle> partIt = hitParticles.iterator();
            while (partIt.hasNext()) {
                HitParticle p = partIt.next();
                if (!p.update()) {
                    partIt.remove();
                    continue;
                }
                drawParticlePoint(matrices, p.pos, p.alpha);
            }
        }

        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        matrices.pop();
    }
    private void drawBeaconBeam(MatrixStack matrices, Vec3d pos, boolean isEvent) {
        Matrix4f matrix = matrices.peek().getPositionMatrix();
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        Color col = isEvent ? new Color(1.0f, 0.3f, 0.3f) : getThemeColor(1.0f);
        float r = col.getRed() / 255f, g = col.getGreen() / 255f, b = col.getBlue() / 255f;

        float w = 0.18f;
        float x = (float) pos.x, y1 = (float) pos.y, y2 = y1 + 120.0f, z = (float) pos.z;

        buffer.vertex(matrix, x - w, y1, z - w).color(r, g, b, 0.45f);
        buffer.vertex(matrix, x - w, y2, z - w).color(r, g, b, 0.0f);
        buffer.vertex(matrix, x + w, y2, z - w).color(r, g, b, 0.0f);
        buffer.vertex(matrix, x + w, y1, z - w).color(r, g, b, 0.45f);

        buffer.vertex(matrix, x + w, y1, z - w).color(r, g, b, 0.45f);
        buffer.vertex(matrix, x + w, y2, z - w).color(r, g, b, 0.0f);
        buffer.vertex(matrix, x + w, y2, z + w).color(r, g, b, 0.0f);
        buffer.vertex(matrix, x + w, y1, z + w).color(r, g, b, 0.45f);

        buffer.vertex(matrix, x + w, y1, z + w).color(r, g, b, 0.45f);
        buffer.vertex(matrix, x + w, y2, z + w).color(r, g, b, 0.0f);
        buffer.vertex(matrix, x - w, y2, z + w).color(r, g, b, 0.0f);
        buffer.vertex(matrix, x - w, y1, z + w).color(r, g, b, 0.45f);

        buffer.vertex(matrix, x - w, y1, z + w).color(r, g, b, 0.45f);
        buffer.vertex(matrix, x - w, y2, z + w).color(r, g, b, 0.0f);
        buffer.vertex(matrix, x - w, y2, z - w).color(r, g, b, 0.0f);
        buffer.vertex(matrix, x - w, y1, z - w).color(r, g, b, 0.45f);

        BufferRenderer.drawWithGlobalProgram(buffer.end());
    }

    private void drawInvisibleBox(MatrixStack matrices, Box box) {
        Matrix4f matrix = matrices.peek().getPositionMatrix();
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        Color col = getThemeColor(1.0f);
        float r = col.getRed() / 255f, g = col.getGreen() / 255f, b = col.getBlue() / 255f, a = 0.28f;
        float x1 = (float) box.minX, y1 = (float) box.minY, z1 = (float) box.minZ;
        float x2 = (float) box.maxX, y2 = (float) box.maxY, z2 = (float) box.maxZ;

        buffer.vertex(matrix, x1, y1, z1).color(r, g, b, a); buffer.vertex(matrix, x2, y1, z1).color(r, g, b, a);
        buffer.vertex(matrix, x2, y1, z2).color(r, g, b, a); buffer.vertex(matrix, x1, y1, z2).color(r, g, b, a);
        buffer.vertex(matrix, x1, y2, z1).color(r, g, b, a); buffer.vertex(matrix, x1, y2, z2).color(r, g, b, a);
        buffer.vertex(matrix, x2, y2, z2).color(r, g, b, a); buffer.vertex(matrix, x2, y2, z1).color(r, g, b, a);
        buffer.vertex(matrix, x1, y1, z1).color(r, g, b, a); buffer.vertex(matrix, x1, y2, z1).color(r, g, b, a);
        buffer.vertex(matrix, x2, y2, z1).color(r, g, b, a); buffer.vertex(matrix, x2, y1, z1).color(r, g, b, a);
        buffer.vertex(matrix, x2, y1, z1).color(r, g, b, a); buffer.vertex(matrix, x2, y2, z1).color(r, g, b, a);
        buffer.vertex(matrix, x2, y2, z2).color(r, g, b, a); buffer.vertex(matrix, x2, y1, z2).color(r, g, b, a);
        buffer.vertex(matrix, x1, y1, z2).color(r, g, b, a); buffer.vertex(matrix, x2, y1, z2).color(r, g, b, a);
        buffer.vertex(matrix, x2, y2, z2).color(r, g, b, a); buffer.vertex(matrix, x1, y2, z2).color(r, g, b, a);
        buffer.vertex(matrix, x1, y1, z1).color(r, g, b, a); buffer.vertex(matrix, x1, y1, z2).color(r, g, b, a);
        buffer.vertex(matrix, x1, y2, z2).color(r, g, b, a); buffer.vertex(matrix, x1, y2, z1).color(r, g, b, a);
        BufferRenderer.drawWithGlobalProgram(buffer.end());
    }

    private void drawTrailRibbon(MatrixStack matrices) {
        Matrix4f matrix = matrices.peek().getPositionMatrix();
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        Color col = getThemeColor(1.0f);
        for (TrailPoint pt : trailPoints) {
            float alpha = (1.0f - pt.getProgress()) * 0.65f;
            buffer.vertex(matrix, (float) pt.pos.x, (float) pt.pos.y, (float) pt.pos.z).color(col.getRed() / 255f, col.getGreen() / 255f, col.getBlue() / 255f, alpha);
            buffer.vertex(matrix, (float) pt.pos.x, (float) pt.pos.y + 0.65f, (float) pt.pos.z).color(col.getRed() / 255f, col.getGreen() / 255f, col.getBlue() / 255f, 0.0f);
        }
        BufferRenderer.drawWithGlobalProgram(buffer.end());
    }

    private void drawChinaHat(MatrixStack matrices, Vec3d topPos) {
        Matrix4f matrix = matrices.peek().getPositionMatrix();
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);
        Color col = getThemeColor(1.0f);
        float r = col.getRed() / 255f, g = col.getGreen() / 255f, b = col.getBlue() / 255f;
        buffer.vertex(matrix, (float) topPos.x, (float) topPos.y + 0.28f, (float) topPos.z).color(r, g, b, 0.75f);
        for (int i = 0; i <= 48; i++) {
            double angle = 2 * Math.PI * i / 48;
            buffer.vertex(matrix, (float) (topPos.x + Math.cos(angle) * 0.58f), (float) topPos.y, (float) (topPos.z + Math.sin(angle) * 0.58f)).color(r, g, b, 0.2f);
        }
        BufferRenderer.drawWithGlobalProgram(buffer.end());
    }

    private void drawNeonRing(MatrixStack matrices, Vec3d center, float radius, float alpha) {
        Matrix4f matrix = matrices.peek().getPositionMatrix();
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        Color col = getThemeColor(1.0f);
        float r = col.getRed() / 255f, g = col.getGreen() / 255f, b = col.getBlue() / 255f;
        for (int i = 0; i <= 60; i++) {
            double angle = 2 * Math.PI * i / 60;
            float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
            buffer.vertex(matrix, (float) center.x + cos * radius, (float) center.y + 0.02f, (float) center.z + sin * radius).color(r, g, b, alpha);
            buffer.vertex(matrix, (float) center.x + cos * (radius + 0.09f), (float) center.y + 0.02f, (float) center.z + sin * (radius + 0.09f)).color(r, g, b, 0.0f);
        }
        BufferRenderer.drawWithGlobalProgram(buffer.end());
    }

    private void drawParticlePoint(MatrixStack matrices, Vec3d pos, float alpha) {
        Matrix4f matrix = matrices.peek().getPositionMatrix();
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        Color col = getThemeColor(1.0f);
        float r = col.getRed() / 255f, g = col.getGreen() / 255f, b = col.getBlue() / 255f, s = 0.045f;
        buffer.vertex(matrix, (float) pos.x - s, (float) pos.y - s, (float) pos.z).color(r, g, b, alpha);
        buffer.vertex(matrix, (float) pos.x - s, (float) pos.y + s, (float) pos.z).color(r, g, b, alpha);
        buffer.vertex(matrix, (float) pos.x + s, (float) pos.y + s, (float) pos.z).color(r, g, b, alpha);
        buffer.vertex(matrix, (float) pos.x + s, (float) pos.y - s, (float) pos.z).color(r, g, b, alpha);
        BufferRenderer.drawWithGlobalProgram(buffer.end());
    }

    private void renderHud(DrawContext context, RenderTickCounter tickCounter) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;

        if (waypointsEnabled && !waypoints.isEmpty()) {
            int wy = 10;
            context.fill(8, wy - 2, 165, wy + 12 + waypoints.size() * 13, 0xAA0D0916);
            context.drawBorder(8, wy - 2, 165, wy + 12 + waypoints.size() * 13, getThemeHex(220));
            context.drawTextWithShadow(client.textRenderer, "§lМЕСТНОСТИ / ЭВЕНТЫ FT", 14, wy, getThemeHex(255));
            wy += 13;

            for (Waypoint wp : waypoints) {
                int dist = (int) client.player.getPos().distanceTo(wp.pos);
                String timerStr = wp.isEvent ? String.format(" §c[%ds]", wp.getRemainingSeconds()) : "";
                String line = String.format("§f%s §7(%dm)%s", wp.name, dist, timerStr);
                context.drawTextWithShadow(client.textRenderer, line, 14, wy, 0xFFFFFFFF);
                wy += 13;
            }
        }

        if (!targetHudEnabled || currentTarget == null || !currentTarget.isAlive()) return;
        int screenWidth = client.getWindow().getScaledWidth();
        int screenHeight = client.getWindow().getScaledHeight();

        int boxWidth = 145, boxHeight = 42;
        int x = screenWidth / 2 + 18, y = screenHeight / 2 - 21;

        float targetHp = currentTarget.getHealth();
        animatedHp = MathHelper.lerp(0.15f, animatedHp, targetHp);
        float maxHp = currentTarget.getMaxHealth();
        float hpRatio = MathHelper.clamp(animatedHp / maxHp, 0.0f, 1.0f);

        context.fill(x, y, x + boxWidth, y + boxHeight, 0xCC0D0916);
        context.drawBorder(x, y, boxWidth, boxHeight, getThemeHex(255));

        String name = currentTarget.getName().getString();
        double dist = client.player.distanceTo(currentTarget);
        context.drawTextWithShadow(client.textRenderer, String.format("%s §7(%.1fm)", name, dist), x + 7, y + 6, 0xFFFFFFFF);

        int barWidth = boxWidth - 14;
        context.fill(x + 7, y + 21, x + 7 + barWidth, y + 33, 0xFF1D152E);
        context.fill(x + 7, y + 21, x + 7 + (int) (barWidth * hpRatio), y + 33, getThemeHex(255));

        String hpText = String.format("%.1f / %.0f HP", targetHp, maxHp);
        context.drawTextWithShadow(client.textRenderer, hpText, x + (boxWidth - client.textRenderer.getWidth(hpText)) / 2, y + 23, 0xFFFFFFFF);
    }

    private static class PulseClickGui extends Screen {
        protected PulseClickGui() { super(Text.literal("Pulse Visuals Menu")); }

        @Override
        public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            this.renderBackground(context, mouseX, mouseY, delta);

            int panelW = 200, panelH = 338;
            int px = (this.width - panelW) / 2, py = (this.height - panelH) / 2;

            context.fill(px, py, px + panelW, py + panelH, 0xE60E0A18);
            context.drawBorder(px, py, panelW, panelH, getThemeHex(255));
            context.fill(px, py, px + panelW, py + 24, getThemeHex(180));
            context.drawCenteredTextWithShadow(this.textRenderer, "§lPULSE VISUALS §r§7FT 1.21.11", px + panelW / 2, py + 8, 0xFFFFFFFF);

            int btnW = panelW - 20, x = px + 10;
            drawModuleButton(context, "Jump Circles", jumpCirclesEnabled, x, py + 32, btnW, mouseX, mouseY);
            drawModuleButton(context, "Target ESP", targetEspEnabled, x, py + 56, btnW, mouseX, mouseY);
            drawModuleButton(context, "Hit Particles", hitParticlesEnabled, x, py + 80, btnW, mouseX, mouseY);
            drawModuleButton(context, "Target HUD", targetHudEnabled, x, py + 104, btnW, mouseX, mouseY);
            drawModuleButton(context, "Trails (Шлейф)", trailsEnabled, x, py + 128, btnW, mouseX, mouseY);
            drawModuleButton(context, "China Hat (Нимб)", chinaHatEnabled, x, py + 152, btnW, mouseX, mouseY);
            drawModuleButton(context, "True Sight (Невидимки)", trueSightEnabled, x, py + 176, btnW, mouseX, mouseY);
            drawModuleButton(context, "Waypoints (Метки 3D)", waypointsEnabled, x, py + 200, btnW, mouseX, mouseY);
            drawModuleButton(context, "FT Event Parser (Чат)", eventParserEnabled, x, py + 224, btnW, mouseX, mouseY);
            drawModuleButton(context, "Auto Target", autoTargetEnabled, x, py + 248, btnW, mouseX, mouseY);
            drawModuleButton(context, "Auto Swap (Totem)", autoSwapTotemEnabled, x, py + 272, btnW, mouseX, mouseY);

            String[] themeNames = {"Тема: Pulse Purple", "Тема: Cyber Pink", "Тема: Aqua Blue"};
            drawModuleButton(context, themeNames[themeIndex], true, x, py + 302, btnW, mouseX, mouseY);
        }


        private void drawModuleButton(DrawContext ctx, String label, boolean active, int x, int y, int w, int mx, int my) {
            boolean hovered = mx >= x && mx <= x + w && my >= y && my <= y + 20;
            int bg = active ? getThemeHex(hovered ? 210 : 150) : (hovered ? 0xFF282038 : 0xFF1A1426);
            ctx.fill(x, y, x + w, y + 20, bg);
            ctx.drawTextWithShadow(this.textRenderer, label, x + 8, y + 6, active ? 0xFFFFFFFF : 0xFFAAAAAA);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            int panelW = 200, panelH = 338;
            int px = (this.width - panelW) / 2, py = (this.height - panelH) / 2;
            int x = px + 10, w = panelW - 20;

            if (mouseX >= x && mouseX <= x + w) {
                if (mouseY >= py + 32 && mouseY <= py + 52) jumpCirclesEnabled = !jumpCirclesEnabled;
                else if (mouseY >= py + 56 && mouseY <= py + 76) targetEspEnabled = !targetEspEnabled;
                else if (mouseY >= py + 80 && mouseY <= py + 100) hitParticlesEnabled = !hitParticlesEnabled;
                else if (mouseY >= py + 104 && mouseY <= py + 124) targetHudEnabled = !targetHudEnabled;
                else if (mouseY >= py + 128 && mouseY <= py + 148) trailsEnabled = !trailsEnabled;
                else if (mouseY >= py + 152 && mouseY <= py + 172) chinaHatEnabled = !chinaHatEnabled;
                else if (mouseY >= py + 176 && mouseY <= py + 196) trueSightEnabled = !trueSightEnabled;
                else if (mouseY >= py + 200 && mouseY <= py + 220) waypointsEnabled = !waypointsEnabled;
                else if (mouseY >= py + 224 && mouseY <= py + 244) eventParserEnabled = !eventParserEnabled;
                else if (mouseY >= py + 248 && mouseY <= py + 268) autoTargetEnabled = !autoTargetEnabled;
                else if (mouseY >= py + 272 && mouseY <= py + 292) autoSwapTotemEnabled = !autoSwapTotemEnabled;
                else if (mouseY >= py + 302 && mouseY <= py + 322) themeIndex = (themeIndex + 1) % 3;
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        public boolean shouldPause() { return false; }
    }

    private static class Waypoint {
        final String name;
        final Vec3d pos;
        final boolean isEvent;
        final long expireAt;

        Waypoint(String name, Vec3d pos, boolean isEvent, long durationMs) {
            this.name = name;
            this.pos = pos;
            this.isEvent = isEvent;
            this.expireAt = durationMs > 0 ? System.currentTimeMillis() + durationMs : 0;
        }

        boolean isExpired() {
            return isEvent && expireAt > 0 && System.currentTimeMillis() > expireAt;
        }

        long getRemainingSeconds() {
            return Math.max(0, (expireAt - System.currentTimeMillis()) / 1000);
        }
    }

    private static class JumpCircle {
        final Vec3d pos;
        final long spawnTime = System.currentTimeMillis();
        JumpCircle(Vec3d pos) { this.pos = pos; }
        float getProgress() { return (System.currentTimeMillis() - spawnTime) / 850.0f; }
    }

    private static class TrailPoint {
        final Vec3d pos;
        final long spawnTime = System.currentTimeMillis();
        TrailPoint(Vec3d pos) { this.pos = pos; }
        float getProgress() { return (System.currentTimeMillis() - spawnTime) / 450.0f; }
    }

    private static class HitParticle {
        Vec3d pos, vel;
        float alpha = 1.0f;
        HitParticle(Vec3d pos) {
            this.pos = pos;
            this.vel = new Vec3d((Math.random() - 0.5) * 0.14, Math.random() * 0.12, (Math.random() - 0.5) * 0.14);
        }
        boolean update() {
            pos = pos.add(vel);
            vel = vel.multiply(0.94).add(0, -0.004, 0);
            alpha -= 0.025f;
            return alpha > 0;
        }
    }
}
