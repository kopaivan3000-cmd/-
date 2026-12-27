package farm.apple;

import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;

// animated colour effect for the first-person hand
public class HandTint implements VertexConsumer {
    public static int mode; // 0 off, 1 plasma, 2 lava, 3 aura

    private final VertexConsumer out;
    private float x, y, z;

    private HandTint(VertexConsumer out) { this.out = out; }

    public static VertexConsumerProvider wrap(VertexConsumerProvider provider) {
        if (mode == 0) return provider;
        return layer -> new HandTint(provider.getBuffer(layer));
    }

    @Override
    public VertexConsumer vertex(float x, float y, float z) {
        this.x = x; this.y = y; this.z = z;
        out.vertex(x, y, z);
        return this;
    }

    @Override
    public VertexConsumer color(int r, int g, int b, int a) {
        double t = (System.currentTimeMillis() % 1000000) / 300.0;
        double w = 0.5 + 0.5 * Math.sin(x * 9 + y * 7 + z * 5 + t);
        double w2 = 0.5 + 0.5 * Math.sin(x * 4 - y * 11 - t * 1.7);
        if (mode == 1) {        // plasma: blue and cyan waves
            r = (int) (40 + 80 * w2); g = (int) (100 + 155 * w); b = 255;
        } else if (mode == 2) { // lava: dark with bright flashes
            double f = Math.pow(w * w2, 3);
            r = (int) (30 + 190 * f); g = (int) (50 + 205 * f); b = (int) (90 + 165 * f);
        } else {                // aura: soft white pulse
            double p = 0.5 + 0.5 * Math.sin(t);
            r = (int) (190 + 65 * p); g = (int) (225 + 30 * p); b = 255;
        }
        out.color(r, g, b, a);
        return this;
    }

    @Override
    public VertexConsumer texture(float u, float v) { out.texture(u, v); return this; }

    @Override
    public VertexConsumer overlay(int u, int v) { out.overlay(u, v); return this; }

    @Override
    public VertexConsumer light(int u, int v) { out.light(240, 240); return this; }

    @Override
    public VertexConsumer normal(float x, float y, float z) { out.normal(x, y, z); return this; }
}
