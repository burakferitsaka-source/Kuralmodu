package com.kuralmodu;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.block.Blocks;
import net.minecraft.entity.mob.Monster;
import net.minecraft.item.Items;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.*;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

public class KuralMod implements ModInitializer {

    // Otomatik algılanan kurallar
    static final String ELMAS = "Elmas Alma";
    static final String KOSU_ZIPLAMA = "Koşu Zıplaması";
    static final String ZIPLAMA = "Zıplama";
    static final String COMELME = "Çömelme";
    static final String YUZME = "Yüzme";
    static final String AGAC = "Ağaç Kırma";
    static final String TAS = "Taş Kırma";
    static final String CANAVAR = "Canavar Öldürme";
    static final String DUSME = "Düşme Hasarı";
    static final String UYKU = "Uyuma";

    // normalize edilmiş ad -> gösterilen ad (sıra korunur)
    static final Map<String, String> aktif = new LinkedHashMap<>();
    // Elle yazılmış (otomatik algılanmayan) kurallar
    static final Set<String> ozel = new HashSet<>();
    static final Map<UUID, Integer> sonZiplama = new HashMap<>();

    static String norm(String s) {
        s = s.trim().toLowerCase(Locale.forLanguageTag("tr"));
        return s.replace('ı', 'i').replace('ş', 's').replace('ç', 'c')
                .replace('ğ', 'g').replace('ö', 'o').replace('ü', 'u')
                .replaceAll("\\s+", " ");
    }

    static void ekle(String ad) { aktif.put(norm(ad), ad); }
    static boolean var(String ad) { return aktif.containsKey(norm(ad)); }

    @Override
    public void onInitialize() {
        for (String r : new String[]{ELMAS, KOSU_ZIPLAMA, ZIPLAMA, COMELME, YUZME, AGAC, TAS, CANAVAR, DUSME, UYKU}) {
            ekle(r);
        }

        // Chat: kural adını yazan kuralı kaldırır
        ServerMessageEvents.CHAT_MESSAGE.register((mesaj, gonderen, params) -> {
            String yazi = norm(mesaj.getContent().getString());
            MinecraftServer server = gonderen.getServer();
            server.execute(() -> {
                String ad = aktif.remove(yazi);
                if (ad != null) {
                    ozel.remove(yazi);
                    baslik(server, "Kural Kalktı", ad, Formatting.GREEN, Formatting.YELLOW);
                }
            });
        });

        // Komutlar
        CommandRegistrationCallback.EVENT.register((dispatcher, reg, env) -> {
            dispatcher.register(literal("kuralekle")
                    .then(argument("kural", StringArgumentType.greedyString())
                            .executes(ctx -> {
                                String yazi = StringArgumentType.getString(ctx, "kural").trim();
                                if (yazi.isEmpty()) return 0;
                                ekle(yazi);
                                ozel.add(norm(yazi));
                                baslik(ctx.getSource().getServer(), "Yeni Kural", yazi, Formatting.RED, Formatting.YELLOW);
                                return 1;
                            })));
            dispatcher.register(literal("kurallar").executes(ctx -> {
                if (aktif.isEmpty()) {
                    ctx.getSource().sendFeedback(() -> Text.literal("Aktif kural yok.").formatted(Formatting.GREEN), false);
                    return 1;
                }
                ctx.getSource().sendFeedback(() -> Text.literal("Aktif kurallar:").formatted(Formatting.GOLD), false);
                for (Map.Entry<String, String> e : aktif.entrySet()) {
                    String etiket = ozel.contains(e.getKey()) ? " (özel)" : "";
                    ctx.getSource().sendFeedback(() -> Text.literal("- " + e.getValue() + etiket).formatted(Formatting.YELLOW), false);
                }
                return 1;
            }));
        });

        // Tick kontrolleri
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                if (!p.isAlive() || p.isSpectator()) continue;

                int ziplama = p.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.JUMP));
                int onceki = sonZiplama.getOrDefault(p.getUuid(), ziplama);
                sonZiplama.put(p.getUuid(), ziplama);
                if (ziplama > onceki) {
                    if (p.isSprinting() && var(KOSU_ZIPLAMA)) { oldur(p, KOSU_ZIPLAMA); continue; }
                    if (var(ZIPLAMA)) { oldur(p, ZIPLAMA); continue; }
                }
                if (var(COMELME) && p.isSneaking()) { oldur(p, COMELME); continue; }
                if (var(YUZME) && p.isTouchingWater()) { oldur(p, YUZME); continue; }
                if (var(ELMAS)) {
                    boolean elmasVar = false;
                    for (int i = 0; i < p.getInventory().size(); i++) {
                        if (p.getInventory().getStack(i).isOf(Items.DIAMOND)) { elmasVar = true; break; }
                    }
                    if (elmasVar) oldur(p, ELMAS);
                }
            }
        });

        // Blok kırma
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (!(player instanceof ServerPlayerEntity sp)) return;
            if (var(AGAC) && state.isIn(BlockTags.LOGS)) oldur(sp, AGAC);
            else if (var(TAS) && state.isOf(Blocks.STONE)) oldur(sp, TAS);
        });

        // Canavar öldürme
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, kaynak) -> {
            if (var(CANAVAR) && entity instanceof Monster && kaynak.getAttacker() instanceof ServerPlayerEntity sp) {
                oldur(sp, CANAVAR);
            }
        });

        // Düşme hasarı
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, kaynak, miktar) -> {
            if (var(DUSME) && entity instanceof ServerPlayerEntity sp && kaynak.isIn(DamageTypeTags.IS_FALL)) {
                oldur(sp, DUSME);
                return false;
            }
            return true;
        });

        // Uyuma
        EntitySleepEvents.START_SLEEPING.register((entity, pos) -> {
            if (var(UYKU) && entity instanceof ServerPlayerEntity sp) oldur(sp, UYKU);
        });
    }

    static void oldur(ServerPlayerEntity p, String kural) {
        MinecraftServer server = p.getServer();
        server.getPlayerManager().broadcast(
                Text.literal(p.getName().getString() + " şu kuralı çiğnedi: " + kural).formatted(Formatting.RED), false);
        p.kill(p.getServerWorld());
    }

    static void baslik(MinecraftServer server, String ust, String alt, Formatting ustRenk, Formatting altRenk) {
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            p.networkHandler.sendPacket(new TitleFadeS2CPacket(10, 70, 20));
            p.networkHandler.sendPacket(new SubtitleS2CPacket(Text.literal(alt).formatted(altRenk)));
            p.networkHandler.sendPacket(new TitleS2CPacket(Text.literal(ust).formatted(ustRenk)));
        }
    }
}
