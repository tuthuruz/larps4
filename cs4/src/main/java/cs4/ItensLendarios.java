package cs4;

import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.LodestoneTracker;

public class ItensLendarios implements ModInitializer {
    private final Map<UUID, UUID> alvos = new HashMap<>();      // bussola: dono -> alvo
    private final Map<UUID, String> disfarces = new HashMap<>(); // relogio: dono -> nick copiado
    private int ticks;

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> dispatcher.register(
            Commands.literal("cs4")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("itens").executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    p.getInventory().add(criar(Items.COMPASS, "bussola", "Bússola Lendária"));
                    p.getInventory().add(criar(Items.CLOCK, "relogio", "Relógio Lendário"));
                    return 1;
                }))
                .then(Commands.literal("disfarce")
                    .then(Commands.argument("nick", StringArgumentType.word()).executes(c -> {
                        ServerPlayer p = c.getSource().getPlayerOrException();
                        String nick = StringArgumentType.getString(c, "nick");
                        if (!nick.matches("[A-Za-z0-9_]{1,16}")) return 0;
                        disfarcar(c.getSource().getServer(), p, nick);
                        return 1;
                    })))
        ));

        UseItemCallback.EVENT.register((player, world, hand) -> {
            String tipo = tipo(player.getItemInHand(hand));
            if (tipo.isEmpty()) return InteractionResult.PASS;
            if (!world.isClientSide() && player instanceof ServerPlayer p) {
                MinecraftServer server = c(p);
                if (tipo.equals("bussola")) trocarAlvo(server, p);
                else trocarDisfarce(server, p);
            }
            return InteractionResult.SUCCESS;
        });

        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
            tirarDisfarce(server, handler.getPlayer()));
    }

    private static MinecraftServer c(ServerPlayer p) {
        return p.level().getServer();
    }

    private static ItemStack criar(Item item, String tipo, String nome) {
        ItemStack s = new ItemStack(item);
        CompoundTag tag = new CompoundTag();
        tag.putString("cs4", tipo);
        s.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        s.set(DataComponents.CUSTOM_NAME, Component.literal("§6§l" + nome));
        s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return s;
    }

    private static String tipo(ItemStack s) {
        CustomData d = s.get(DataComponents.CUSTOM_DATA);
        return d == null ? "" : d.copyTag().getStringOr("cs4", "");
    }

    private static List<ServerPlayer> outros(MinecraftServer server, ServerPlayer p) {
        return server.getPlayerList().getPlayers().stream()
            .filter(o -> !o.getUUID().equals(p.getUUID()))
            .sorted(Comparator.comparing(ServerPlayer::getScoreboardName)).toList();
    }

    private void trocarAlvo(MinecraftServer server, ServerPlayer p) {
        List<ServerPlayer> lista = outros(server, p);
        if (lista.isEmpty()) {
            p.sendSystemMessage(Component.literal("Não há outro jogador para rastrear."));
            return;
        }
        int i = 0;
        for (int n = 0; n < lista.size(); n++)
            if (lista.get(n).getUUID().equals(alvos.get(p.getUUID()))) i = (n + 1) % lista.size();
        alvos.put(p.getUUID(), lista.get(i).getUUID());
        p.sendSystemMessage(Component.literal("Rastreando: " + lista.get(i).getScoreboardName()));
    }

    // Clique: passa pelos jogadores online e, no fim, volta ao normal
    private void trocarDisfarce(MinecraftServer server, ServerPlayer p) {
        List<String> nomes = outros(server, p).stream().map(ServerPlayer::getScoreboardName).toList();
        String atual = disfarces.get(p.getUUID());
        int prox = atual == null ? 0 : nomes.indexOf(atual) + 1;
        if (atual != null && (prox == 0 || prox >= nomes.size())) {
            tirarDisfarce(server, p);
            p.sendSystemMessage(Component.literal("Disfarce removido."));
        } else if (nomes.isEmpty()) {
            p.sendSystemMessage(Component.literal("Sozinho? Use /cs4 disfarce <nick>"));
        } else {
            disfarcar(server, p, nomes.get(prox));
        }
    }

    private static String marca(ServerPlayer p) {
        return "cs4_" + p.getUUID().toString().replace("-", "");
    }

    private static void rodar(MinecraftServer server, String comando) {
        server.getCommands().performPrefixedCommand(
            server.createCommandSourceStack().withSuppressedOutput(), comando);
    }

    private void disfarcar(MinecraftServer server, ServerPlayer p, String nick) {
        tirarDisfarce(server, p);
        disfarces.put(p.getUUID(), nick);
        rodar(server, "execute at " + p.getScoreboardName() + " run summon minecraft:mannequin ~ ~ ~ "
            + "{Tags:[\"" + marca(p) + "\"],profile:{name:\"" + nick + "\"},CustomName:\"" + nick
            + "\",CustomNameVisible:1b,Invulnerable:1b,NoGravity:1b,hide_description:1b}");
        p.sendSystemMessage(Component.literal("Disfarçado de " + nick));
    }

    private void tirarDisfarce(MinecraftServer server, ServerPlayer p) {
        if (disfarces.remove(p.getUUID()) == null) return;
        rodar(server, "kill @e[type=minecraft:mannequin,tag=" + marca(p) + "]");
        p.removeEffect(MobEffects.INVISIBILITY);
    }

    private void tick(MinecraftServer server) {
        ticks++;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (disfarces.containsKey(p.getUUID())) {
                p.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 40, 0, false, false));
                rodar(server, "execute at " + p.getScoreboardName() + " rotated as " + p.getScoreboardName()
                    + " run tp @e[type=minecraft:mannequin,tag=" + marca(p) + "] ~ ~ ~ ~ ~");
            }
            UUID id = alvos.get(p.getUUID());
            if (id == null || ticks % 10 != 0) continue;
            ServerPlayer alvo = server.getPlayerList().getPlayer(id);
            if (alvo == null) continue;
            LodestoneTracker rumo = new LodestoneTracker(
                Optional.of(GlobalPos.of(alvo.level().dimension(), alvo.blockPosition())), false);
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                ItemStack s = p.getInventory().getItem(i);
                if (tipo(s).equals("bussola")) s.set(DataComponents.LODESTONE_TRACKER, rumo);
            }
        }
    }
}
