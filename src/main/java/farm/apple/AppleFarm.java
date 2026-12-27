package farm.apple;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BarrelBlock;
import net.minecraft.block.Block;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.EnderChestBlock;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.screen.ingame.ShulkerBoxScreen;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.CropBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.HoeItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;

public class AppleFarm implements ClientModInitializer {
    private static final int APPLE = 0, CARROT = 1, EVENT = 2, HAND = 3, POINTS = 4, ATMO = 5;
    private static final String[] HAND_MODES = {"ВЫКЛ", "Plasma", "Lava", "Aura"};
    private static final String[] ATMO_MODES = {"ВЫКЛ", "Новый год", "Дождь"};
    private int atmo;
    private static final String[] NAMES = {"AppleFarm", "CarrotFarm", "EventFarm", "ShaderHand", "Points", "Atmosphere"};

    private final boolean[] on = new boolean[6];
    private final int[] keys = {GLFW.GLFW_KEY_R, -1, GLFW.GLFW_KEY_G, -1, -1, -1};
    private final boolean[] held = new boolean[6];
    private boolean menuHeld;
    private int lootTicks;   // time left to wait for the chest
    private int lootOpen;    // ticks since the chest opened
    private int lootSlot;
    private BlockPos spot;
    private int hoeSlot;
    private int delay;

    @Override
    public void onInitializeClient() {
        loadKeys();
        HudRenderCallback.EVENT.register((context, counter) -> drawHud(context));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) {
            for (int i = 0; i < on.length; i++) on[i] = false;
            return;
        }
        long window = mc.getWindow().getHandle();
        boolean menu = InputUtil.isKeyPressed(window, GLFW.GLFW_KEY_RIGHT_SHIFT);
        if (mc.currentScreen == null) {
            if (menu && !menuHeld) mc.setScreen(new Menu());
        }
        // binds work in the game, EventFarm also inside an open chest
        boolean inChest = mc.currentScreen instanceof GenericContainerScreen
                || mc.currentScreen instanceof ShulkerBoxScreen;
        for (int i = 0; i < keys.length; i++) {
            boolean down = keys[i] >= 0 && InputUtil.isKeyPressed(window, keys[i]);
            if (down && !held[i] && (mc.currentScreen == null || (i == EVENT && inChest))) {
                if (i == EVENT) startLoot(mc);
                else toggle(mc, i);
            }
            held[i] = down;
        }
        menuHeld = menu;

        if (on[ATMO]) atmosphere(mc);
        if (lootTicks > 0) { lootTick(mc); return; }
        if (mc.currentScreen != null) return;
        if (!on[APPLE] && !on[CARROT]) return;
        if (delay > 0) { delay--; return; }

        mc.player.getInventory().selectedSlot = hoeSlot;
        ItemStack hoe = mc.player.getMainHandStack();
        int farm = on[APPLE] ? APPLE : CARROT;
        if (!(hoe.getItem() instanceof HoeItem)) { stop(mc, farm, "нет мотыги"); return; }
        if (hoe.getMaxDamage() - hoe.getDamage() <= 5) { stop(mc, farm, "мотыга почти сломана"); return; }
        if (farm == APPLE) appleTick(mc);
        else carrotTick(mc);
    }

    private void toggle(MinecraftClient mc, int module) {
        if (module == HAND) {
            HandTint.mode = (HandTint.mode + 1) % HAND_MODES.length;
            on[HAND] = HandTint.mode != 0;
            say(mc, "ShaderHand: " + HAND_MODES[HandTint.mode]);
            return;
        }
        if (module == ATMO) {
            atmo = (atmo + 1) % ATMO_MODES.length;
            on[ATMO] = atmo != 0;
            if (atmo != 2) mc.world.setRainGradient(mc.world.getLevelProperties().isRaining() ? 1f : 0f);
            say(mc, "Atmosphere: " + ATMO_MODES[atmo]);
            return;
        }
        if (module == POINTS) {
            on[POINTS] = !on[POINTS];
            return;
        }
        if (on[module]) { stop(mc, module, "выключено"); return; }
        if (!startFarm(mc, module)) return;
        on[module] = true;
        say(mc, NAMES[module] + ": включено");
    }

    private boolean startFarm(MinecraftClient mc, int module) {
        ClientPlayerEntity player = mc.player;
        if (!(player.getMainHandStack().getItem() instanceof HoeItem)
                || !player.getOffHandStack().isOf(Items.BONE_MEAL)) {
            say(mc, "Мотыгу в первую руку, костную муку во вторую");
            return false;
        }
        if (!(mc.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            say(mc, "Посмотри на землю");
            return false;
        }
        BlockPos looked = hit.getBlockPos();
        BlockState state = mc.world.getBlockState(looked);
        boolean soil = state.isIn(BlockTags.DIRT) || state.isOf(Blocks.FARMLAND);
        boolean plant = module == APPLE ? state.isOf(Blocks.OAK_SAPLING) : state.isOf(Blocks.CARROTS);
        if (!soil && !plant) { say(mc, "Посмотри на землю или грядку"); return false; }
        // apple: spot is the sapling; carrot: spot is the soil in the middle of a 3x3 bed
        if (module == APPLE) spot = plant ? looked.toImmutable() : looked.up();
        else spot = plant ? looked.down() : looked.toImmutable();
        hoeSlot = player.getInventory().selectedSlot;
        on[APPLE] = false;
        on[CARROT] = false;
        delay = 0;
        return true;
    }

    private void stop(MinecraftClient mc, int module, String reason) {
        on[module] = false;
        mc.interactionManager.cancelBlockBreaking();
        say(mc, NAMES[module] + ": " + reason);
    }

    private void say(MinecraftClient mc, String text) {
        if (mc.player != null) mc.player.sendMessage(Text.literal(text), true);
    }

    // ---------- PvE: loot a chest ----------
    private void startLoot(MinecraftClient mc) {
        ClientPlayerEntity player = mc.player;
        boolean open = player.currentScreenHandler instanceof GenericContainerScreenHandler
                || player.currentScreenHandler instanceof ShulkerBoxScreenHandler;
        if (!open) {
            if (!(mc.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
                say(mc, "EventFarm: посмотри на сундук");
                return;
            }
            Block block = mc.world.getBlockState(hit.getBlockPos()).getBlock();
            if (!(block instanceof ChestBlock || block instanceof BarrelBlock
                    || block instanceof EnderChestBlock || block instanceof ShulkerBoxBlock)) {
                say(mc, "EventFarm: посмотри на сундук");
                return;
            }
            mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
        }
        lootTicks = 100;
        lootOpen = 0;
        lootSlot = 0;
    }

    private void lootTick(MinecraftClient mc) {
        ScreenHandler handler = mc.player.currentScreenHandler;
        int size;
        if (handler instanceof GenericContainerScreenHandler chest) size = chest.getRows() * 9;
        else if (handler instanceof ShulkerBoxScreenHandler) size = 27;
        else {
            // not open yet, or closed by the player
            lootTicks = lootOpen > 0 ? 0 : lootTicks - 1;
            return;
        }
        lootOpen++;
        if (lootOpen < 6) return; // wait for the items to arrive
        while (lootSlot < size && !handler.getSlot(lootSlot).hasStack()) lootSlot++;
        if (lootSlot < size) {
            mc.interactionManager.clickSlot(handler.syncId, lootSlot, 0, SlotActionType.QUICK_MOVE, mc.player);
            lootSlot++;
            return;
        }
        mc.player.closeHandledScreen();
        lootTicks = 0;
        say(mc, "EventFarm: сундук залутан");
    }

    // ---------- PvE: carrots ----------
    private void carrotTick(MinecraftClient mc) {
        ClientPlayerEntity player = mc.player;
        BlockPos till = null, empty = null, young = null;
        for (BlockPos p : BlockPos.iterate(spot.add(-1, 0, -1), spot.add(1, 0, 1))) {
            if (player.getEyePos().distanceTo(Vec3d.ofCenter(p)) > player.getBlockInteractionRange()) continue;
            BlockState soil = mc.world.getBlockState(p);
            BlockState crop = mc.world.getBlockState(p.up());
            if (crop.isOf(Blocks.CARROTS)) {
                if (((CropBlock) crop.getBlock()).isMature(crop)) {
                    lookAt(player, Vec3d.ofBottomCenter(p.up()).add(0, 0.2, 0));
                    mc.interactionManager.attackBlock(p.up(), Direction.UP);
                    player.swingHand(Hand.MAIN_HAND);
                    delay = 4;
                    return;
                }
                young = p.toImmutable();
            } else if (crop.isAir()) {
                if (soil.isOf(Blocks.FARMLAND)) empty = p.toImmutable();
                else if (soil.isIn(BlockTags.DIRT)) till = p.toImmutable();
            }
        }
        if (till != null) {
            use(mc, till, Hand.MAIN_HAND);
        } else if (empty != null) {
            if (!selectItem(player, Items.CARROT)) { stop(mc, CARROT, "нет моркови в хотбаре"); return; }
            use(mc, empty, Hand.MAIN_HAND);
        } else if (young != null) {
            if (!player.getOffHandStack().isOf(Items.BONE_MEAL)) { stop(mc, CARROT, "кончилась костная мука"); return; }
            use(mc, young.up(), Hand.OFF_HAND);
        }
        delay = 5;
    }

    // ---------- PvE: apples ----------
    private void appleTick(MinecraftClient mc) {
        ClientPlayerEntity player = mc.player;
        BlockState state = mc.world.getBlockState(spot);
        if (state.isAir()) {
            if (!selectItem(player, Items.OAK_SAPLING)) { stop(mc, APPLE, "нет саженцев в хотбаре"); return; }
            use(mc, spot.down(), Hand.MAIN_HAND);
            delay = 6;
            return;
        }
        if (state.isOf(Blocks.OAK_SAPLING)) {
            if (!player.getOffHandStack().isOf(Items.BONE_MEAL)) { stop(mc, APPLE, "кончилась костная мука"); return; }
            use(mc, spot, Hand.OFF_HAND);
            delay = 5;
            return;
        }
        Vec3d eye = player.getEyePos();
        List<BlockPos> targets = new ArrayList<>();
        for (BlockPos p : BlockPos.iterate(spot.add(-3, 0, -3), spot.add(3, 8, 3))) {
            if (isTree(mc.world.getBlockState(p))
                    && eye.distanceTo(Vec3d.ofCenter(p)) <= player.getBlockInteractionRange()) {
                targets.add(p.toImmutable());
            }
        }
        targets.sort(Comparator.comparingInt((BlockPos p) -> p.getY()).reversed());
        for (BlockPos p : targets) {
            BlockHitResult hit = mc.world.raycast(new RaycastContext(eye, Vec3d.ofCenter(p),
                    RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK) continue;
            if (!isTree(mc.world.getBlockState(hit.getBlockPos()))) continue;
            lookAt(player, hit.getPos());
            mc.interactionManager.updateBlockBreakingProgress(hit.getBlockPos(), hit.getSide());
            player.swingHand(Hand.MAIN_HAND);
            return;
        }
        delay = 20;
    }

    private boolean isTree(BlockState state) {
        return state.isOf(Blocks.OAK_LEAVES) || state.isOf(Blocks.OAK_LOG);
    }

    private boolean selectItem(ClientPlayerEntity player, Item item) {
        for (int slot = 0; slot < 9; slot++) {
            if (player.getInventory().getStack(slot).isOf(item)) {
                player.getInventory().selectedSlot = slot;
                return true;
            }
        }
        return false;
    }

    // right-click the top of a block
    private void use(MinecraftClient mc, BlockPos pos, Hand hand) {
        Vec3d point = Vec3d.ofCenter(pos).add(0, mc.world.getBlockState(pos).isIn(BlockTags.CROPS) ? -0.3 : 0.45, 0);
        lookAt(mc.player, point);
        mc.interactionManager.interactBlock(mc.player, hand,
                new BlockHitResult(point, Direction.UP, pos, false));
        mc.player.swingHand(hand);
    }

    private void lookAt(ClientPlayerEntity player, Vec3d target) {
        Vec3d d = target.subtract(player.getEyePos());
        double flat = Math.sqrt(d.x * d.x + d.z * d.z);
        player.setYaw((float) Math.toDegrees(Math.atan2(d.z, d.x)) - 90f);
        player.setPitch((float) -Math.toDegrees(Math.atan2(d.y, flat)));
    }

    // ---------- Saved key binds ----------
    private Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("applefarm.properties");
    }

    private void loadKeys() {
        if (!Files.exists(configFile())) return;
        try (InputStream in = Files.newInputStream(configFile())) {
            Properties props = new Properties();
            props.load(in);
            for (int i = 0; i < keys.length; i++) {
                keys[i] = Integer.parseInt(props.getProperty(NAMES[i], String.valueOf(keys[i])));
            }
        } catch (Exception e) {
            System.err.println("applefarm: cannot read config: " + e);
        }
    }

    private void saveKeys() {
        try (OutputStream out = Files.newOutputStream(configFile())) {
            Properties props = new Properties();
            for (int i = 0; i < keys.length; i++) props.setProperty(NAMES[i], String.valueOf(keys[i]));
            props.store(out, "key binds");
        } catch (Exception e) {
            System.err.println("applefarm: cannot save config: " + e);
        }
    }

    // ---------- Visual ----------
    // client side only: other players do not see it
    private void atmosphere(MinecraftClient mc) {
        if (mc.isPaused()) return;
        if (atmo == 2) {
            mc.world.setRainGradient(1f);
            return;
        }
        var random = mc.player.getRandom();
        for (int i = 0; i < 12; i++) {
            mc.world.addParticle(ParticleTypes.SNOWFLAKE,
                    mc.player.getX() + (random.nextDouble() - 0.5) * 24,
                    mc.player.getY() + 2 + random.nextDouble() * 8,
                    mc.player.getZ() + (random.nextDouble() - 0.5) * 24,
                    0, -0.05, 0);
        }
        if (random.nextInt(10) == 0) {
            mc.world.addParticle(ParticleTypes.END_ROD,
                    mc.player.getX() + (random.nextDouble() - 0.5) * 16,
                    mc.player.getY() + 4 + random.nextDouble() * 4,
                    mc.player.getZ() + (random.nextDouble() - 0.5) * 16,
                    0, -0.02, 0);
        }
    }

    // active potion effects, top right
    private void drawPoints(DrawContext c, MinecraftClient mc) {
        int y = 56;
        for (var effect : mc.player.getStatusEffects()) {
            int sec = effect.getDuration() / 20;
            String time = effect.isInfinite() ? "--:--" : String.format("%d:%02d", sec / 60, sec % 60);
            String text = effect.getEffectType().value().getName().getString()
                    + " " + (effect.getAmplifier() + 1) + "  " + time;
            int w = mc.textRenderer.getWidth(text) + 12;
            int x = mc.getWindow().getScaledWidth() - w - 4;
            round(c, x, y, w, 15, 5, color(0x1E1B2E, 0.85f));
            c.drawText(mc.textRenderer, text, x + 6, y + 4, 0xFFFFFFFF, false);
            y += 18;
        }
    }

    // ---------- GUI ----------
    private static final int ACCENT = 0x8B7CF6;

    private static int color(int rgb, float alpha) {
        return ((int) (Math.max(0f, Math.min(1f, alpha)) * 255) << 24) | rgb;
    }

    private static void round(DrawContext c, int x, int y, int w, int h, int r, int argb) {
        for (int i = 0; i < r; i++) {
            double dy = r - i - 0.5;
            int inset = (int) Math.round(r - Math.sqrt(r * r - dy * dy));
            c.fill(x + inset, y + i, x + w - inset, y + i + 1, argb);
            c.fill(x + inset, y + h - i - 1, x + w - inset, y + h - i, argb);
        }
        c.fill(x, y + r, x + w, y + h - r, argb);
    }

    // small bar at the top: name, FPS, ping and enabled modules
    private void drawHud(DrawContext c) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        int ping = 0;
        if (mc.getNetworkHandler() != null) {
            var entry = mc.getNetworkHandler().getPlayerListEntry(mc.player.getUuid());
            if (entry != null) ping = entry.getLatency();
        }
        if (on[POINTS]) drawPoints(c, mc);
        String info = "DropDlc  |  " + mc.getCurrentFps() + " FPS  |  " + ping + " ms";
        int w = mc.textRenderer.getWidth(info) + 16;
        int x = (mc.getWindow().getScaledWidth() - w) / 2;
        round(c, x, 4, w, 16, 6, color(0x1E1B2E, 0.85f));
        c.drawText(mc.textRenderer, info, x + 8, 8, 0xFFFFFFFF, false);
        int y = 24;
        for (int i = 0; i < on.length; i++) {
            if (!on[i]) continue;
            int tw = mc.textRenderer.getWidth(NAMES[i]) + 12;
            int tx = (mc.getWindow().getScaledWidth() - tw) / 2;
            round(c, tx, y, tw, 14, 5, color(ACCENT, 0.85f));
            c.drawText(mc.textRenderer, NAMES[i], tx + 6, y + 3, 0xFFFFFFFF, false);
            y += 17;
        }
    }

    private class Menu extends Screen {
        private static final int W = 136, H = 170, GAP = 10;
        private final String[] titles = {"PvE", "Event", "Visual"};
        private final int[][] columns = {{APPLE, CARROT}, {EVENT}, {HAND, POINTS, ATMO}};
        private final long opened = System.currentTimeMillis();
        private final float[] knob = new float[6];
        private int binding = -1;

        Menu() {
            super(Text.literal("DropDlc"));
            for (int i = 0; i < 6; i++) knob[i] = on[i] ? 1 : 0;
        }

        private int columnX(int column) {
            return (width - (titles.length * (W + GAP) - GAP)) / 2 + column * (W + GAP);
        }

        private float progress(int delayMs) {
            float t = Math.max(0f, Math.min(1f, (System.currentTimeMillis() - opened - delayMs) / 400f));
            float inv = 1 - t;
            return 1 - inv * inv * inv;
        }

        @Override
        public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        }

        @Override
        public void render(DrawContext c, int mouseX, int mouseY, float delta) {
            c.fill(0, 0, width, height, color(0x000000, 0.45f * progress(0)));
            int top = (height - H) / 2;
            for (int col = 0; col < titles.length; col++) {
                float a = progress(col * 110);
                if (a < 0.05f) continue;
                int x = columnX(col);
                c.getMatrices().push();
                c.getMatrices().translate(0f, (1 - a) * 50f, 0f);
                round(c, x, top, W, H, 9, color(0x1E1B2E, 0.92f * a));
                c.drawText(textRenderer, titles[col], x + 10, top + 9, color(0xFFFFFF, a), false);
                c.fill(x + 8, top + 22, x + W - 8, top + 23, color(ACCENT, a));
                int y = top + 28;
                for (int m : columns[col]) {
                    boolean hover = mouseX >= x + 5 && mouseX < x + W - 5 && mouseY >= y && mouseY < y + 36;
                    round(c, x + 5, y, W - 10, 36, 6, color(hover ? 0x3A3556 : 0x2B2740, a));
                    String label = m == HAND && on[m] ? HAND_MODES[HandTint.mode]
                            : m == ATMO && on[m] ? ATMO_MODES[atmo] : NAMES[m];
                    c.drawText(textRenderer, label, x + 11, y + 6, color(0xFFFFFF, a), false);
                    if (m != EVENT) {
                        knob[m] += ((on[m] ? 1 : 0) - knob[m]) * Math.min(1f, delta * 0.6f);
                        int sx = x + W - 34;
                        round(c, sx, y + 4, 22, 12, 6, color(on[m] ? ACCENT : 0x55506B, a));
                        round(c, sx + 1 + Math.round(knob[m] * 10), y + 5, 10, 10, 5, color(0xFFFFFF, a));
                    }
                    String key = binding == m ? "нажми..." : keys[m] < 0 ? "нет"
                            : InputUtil.fromKeyCode(keys[m], 0).getLocalizedText().getString();
                    c.drawText(textRenderer, "Клавиша: " + key, x + 11, y + 23, color(0xA9A3C4, a), false);
                    y += 40;
                }
                c.getMatrices().pop();
            }
        }

        // top half of a card: run the module, bottom half: change its key
        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            int top = (height - H) / 2;
            for (int col = 0; col < titles.length; col++) {
                int x = columnX(col);
                int y = top + 28;
                for (int m : columns[col]) {
                    if (mouseX >= x + 5 && mouseX < x + W - 5 && mouseY >= y && mouseY < y + 36) {
                        if (mouseY >= y + 19) {
                            binding = m;
                        } else if (m == EVENT) {
                            close();
                            startLoot(client);
                        } else {
                            AppleFarm.this.toggle(client, m);
                        }
                        return true;
                    }
                    y += 40;
                }
            }
            return false;
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (binding >= 0) {
                boolean clear = keyCode == GLFW.GLFW_KEY_ESCAPE || keyCode == GLFW.GLFW_KEY_DELETE
                        || keyCode == GLFW.GLFW_KEY_RIGHT_SHIFT;
                keys[binding] = clear ? -1 : keyCode;
                held[binding] = true; // do not toggle until released
                binding = -1;
                saveKeys();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_RIGHT_SHIFT) { close(); return true; }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }

        @Override
        public boolean shouldPause() {
            return false;
        }
    }
}
