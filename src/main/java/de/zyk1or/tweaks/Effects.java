package de.zyk1or.tweaks;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import java.util.*;

public class Effects {
    public static final String[] TYPES = {"Shockwave", "Vortex", "Comet Swarm"};
    private record Active(Entity follow, Vec3d pos, int type, int color, boolean shiny, float size, float density, long start, float life) { }
    private static final List<Active> ACTIVE = new ArrayList<>();
    private static final Map<Integer, Long> ATTACKED = new HashMap<>();

    public static int color(Config.Effect e) { return 0xFFFFFF & MathHelper.hsvToRgb(e.hue % 0.999f, e.sat, e.bri); }

    public static void spawn(Config.Effect e, Vec3d pos) { add(e, null, pos); }

    // Effekt, der mit dem Spieler mitfliegt (Totem in der Luft)
    public static void spawnOn(Config.Effect e, Entity target) { add(e, target, target.getEntityPos()); }

    private static void add(Config.Effect e, Entity follow, Vec3d pos) {
        if (!Zyk.cfg.modEnabled || !e.on || ACTIVE.size() > 20) return;
        ACTIVE.add(new Active(follow, pos, e.type, color(e), e.shiny, e.size, e.density, System.currentTimeMillis(), 900f / e.speed));
    }

    private static Entity maceTarget;
    private static long maceTime;

    public static void maceAttack(Entity target) { maceTarget = target; maceTime = System.currentTimeMillis(); }

    // Der Server spielt den Smash-Sound nur bei einem echten Smash ab, und zwar an der Position des Angreifers
    public static void maceSmash(Vec3d soundPos) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (maceTarget == null || mc.player == null || System.currentTimeMillis() - maceTime > 1500) return;
        if (mc.player.getEntityPos().distanceTo(soundPos) > 12) return;
        spawn(Zyk.cfg.mace, maceTarget.getEntityPos());
        maceTarget = null;
    }

    public static void attacked(int id) { ATTACKED.put(id, System.currentTimeMillis()); }
    public static boolean recentlyAttacked(int id) {
        Long t = ATTACKED.remove(id);
        return t != null && System.currentTimeMillis() - t < 5000;
    }

    public static void tick() {
        long now = System.currentTimeMillis();
        ACTIVE.removeIf(a -> now - a.start > a.life);
        ATTACKED.values().removeIf(t -> now - t > 5000);
    }

    public static void render(WorldRenderContext ctx) {
        if (ACTIVE.isEmpty() || ctx.consumers() == null || ctx.matrices() == null) return;
        Vec3d cam = MinecraftClient.getInstance().gameRenderer.getCamera().getCameraPos();
        VertexConsumer vc = ctx.consumers().getBuffer(RenderLayers.debugQuads());
        long now = System.currentTimeMillis();
        for (Active a : ACTIVE) {
            float t = MathHelper.clamp((now - a.start) / a.life, 0f, 1f);
            Vec3d pos = a.follow == null || a.follow.isRemoved() ? a.pos
                    : a.follow.getLerpedPos(MinecraftClient.getInstance().getRenderTickCounter().getTickProgress(false));
            ctx.matrices().push();
            ctx.matrices().translate(pos.x - cam.x, pos.y - cam.y, pos.z - cam.z);
            Matrix4f m = ctx.matrices().peek().getPositionMatrix();
            int alpha = (int) (230 * (1 - t));
            int col = (alpha << 24) | a.color;
            int core = a.shiny ? 0xFFFFFF : a.color;
            // aus der Ferne etwas breiter, damit dünne Ringe sichtbar bleiben
            float minW = (float) pos.distanceTo(cam) * 0.004f;
            if (a.type == 0) { // Shockwave: zwei glühende Ringe
                float r = (0.3f + 2.2f * (1 - (1 - t) * (1 - t))) * a.size;
                glowRing(vc, m, r, Math.max(minW, 0.07f * a.density), 0.1f, col, core);
                glowRing(vc, m, r * 0.65f, Math.max(minW, 0.04f * a.density), 0.9f, col, core);
            } else if (a.type == 1) { // Vortex: drei Spiralen nach oben
                int n = Math.max(6, (int) (18 * a.density));
                for (int s = 0; s < 3; s++) for (int i = 0; i < n; i++) {
                    float f = i / (float) n;
                    float ang = f * 7f + s * 2.094f + t * 9f;
                    float r = (1.2f - f * 0.7f) * a.size;
                    dot(vc, m, MathHelper.cos(ang) * r, f * 2.4f * t + 0.1f, MathHelper.sin(ang) * r, Math.max(minW, 0.06f), col, core);
                }
            } else { // Comet Swarm: Kometen mit Schweif
                int n = Math.max(3, (int) (9 * a.density));
                for (int i = 0; i < n; i++) for (int tail = 0; tail < 6; tail++) {
                    float p = Math.max(0, t - tail * 0.035f);
                    float ang = i * 2.399f + p * 2f;
                    float r = p * 2.6f * a.size;
                    float y = 1f + MathHelper.sin(p * 3.14f) * (0.6f + (i % 3) * 0.4f);
                    int c = ((alpha * (6 - tail) / 6) << 24) | a.color;
                    dot(vc, m, MathHelper.cos(ang) * r, y, MathHelper.sin(ang) * r, Math.max(minW, 0.09f - tail * 0.011f), c, core);
                }
            }
            ctx.matrices().pop();
        }
    }

    // Ring mit weißer Mitte und farbigem Leuchten nach innen und außen
    private static void glowRing(VertexConsumer vc, Matrix4f m, float r, float w, float y, int col, int core) {
        int clear = col & 0xFFFFFF;
        int mid = (col & 0xFF000000) | core;
        band(vc, m, Math.max(0, r - 3.5f * w), Math.max(0, r - w), y, clear, col);
        band(vc, m, Math.max(0, r - w), r, y, col, mid);
        band(vc, m, r, r + w, y, mid, col);
        band(vc, m, r + w, r + 3.5f * w, y, col, clear);
    }

    private static void band(VertexConsumer vc, Matrix4f m, float r1, float r2, float y, int c1, int c2) {
        for (int i = 0; i < 64; i++) {
            float a = i * MathHelper.TAU / 64, b = (i + 1) * MathHelper.TAU / 64;
            float ca = MathHelper.cos(a), sa = MathHelper.sin(a), cb = MathHelper.cos(b), sb = MathHelper.sin(b);
            vc.vertex(m, ca * r1, y, sa * r1).color(c1);
            vc.vertex(m, cb * r1, y, sb * r1).color(c1);
            vc.vertex(m, cb * r2, y, sb * r2).color(c2);
            vc.vertex(m, ca * r2, y, sa * r2).color(c2);
        }
    }

    // Leuchtpunkt aus drei gekreuzten Flächen: Mitte hell, Rand läuft farbig aus
    private static void dot(VertexConsumer vc, Matrix4f m, float x, float y, float z, float s, int col, int core) {
        int mid = (col & 0xFF000000) | core;
        int edge = (col & 0xFFFFFF) | (((col >>> 24) / 3) << 24);
        float g = s * 2f;
        float[][] axes = {{g, 0, 0, 0, g, 0}, {0, 0, g, 0, g, 0}, {g, 0, 0, 0, 0, g}};
        for (float[] p : axes) {
            for (int i = 0; i < 4; i++) {
                float c1 = i == 0 ? 1 : i == 2 ? -1 : 0, s1 = i == 1 ? 1 : i == 3 ? -1 : 0;
                float c2 = -s1, s2 = c1;
                vc.vertex(m, x, y, z).color(mid);
                vc.vertex(m, x + p[0] * c1 + p[3] * s1, y + p[1] * c1 + p[4] * s1, z + p[2] * c1 + p[5] * s1).color(edge);
                vc.vertex(m, x + p[0] * c2 + p[3] * s2, y + p[1] * c2 + p[4] * s2, z + p[2] * c2 + p[5] * s2).color(edge);
                vc.vertex(m, x, y, z).color(mid);
            }
        }
    }
}
