package cs4;

import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.block.Blocks;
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
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.LodestoneTracker;

public class ItensLendarios implements ModInitializer {
    private final Map<UUID, UUID> alvos = new HashMap<>();      // bussola: dono -> alvo
    private int ticks;

    private record Def(String base, String nome, String extra) {}
    private static final Map<String, Def> DEFS = new LinkedHashMap<>();
    private static final Set<String> ARMADURA = Set.of("gemeosA", "gemeosB", "botas");
    static {
        DEFS.put("espada",   new Def("golden_sword", "Espada Lendária do Caçador", ",enchantments={knockback:10}"));
        DEFS.put("pena",     new Def("feather", "Pena Lendária", ""));
        DEFS.put("picareta", new Def("iron_pickaxe", "Picareta Lendária", ",enchantments={efficiency:10,fortune:3}"));
        DEFS.put("batata",   new Def("poisonous_potato", "Batata Lendária do Bobo", ""));
        DEFS.put("dragao",   new Def("dragon_head", "Dragão Lendário", ""));
        DEFS.put("escudo",   new Def("shield", "Escudo Lendário", ""));
        DEFS.put("pocao",    new Def("lingering_potion", "Poção Lendária", ""));
        DEFS.put("tridente", new Def("trident", "Tridente Lendário", ""));
        DEFS.put("gemeosA",  new Def("netherite_helmet", "Capacete Lendário dos Gêmeos (A)", ""));
        DEFS.put("gemeosB",  new Def("netherite_helmet", "Capacete Lendário dos Gêmeos (B)", ""));
        DEFS.put("botas",    new Def("netherite_boots", "Bota Lendária", ""));
        DEFS.put("lampiao",  new Def("lantern", "Lampião Lendário", ""));
    }

    private final Map<UUID, Integer> recarga = new HashMap<>();
    private final Set<UUID> herdeiros = new HashSet<>();
    private boolean gemeosLigados;
    private float vidaGemeos, ultimaA, ultimaB;

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> dispatcher.register(
            Commands.literal("cs4")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("itens").executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    p.getInventory().add(criar(Items.COMPASS, "bussola", "Bússola Lendária"));
                    p.getInventory().add(criar(Items.CLOCK, "relogio", "Relógio Lendário"));
                    for (String id : DEFS.keySet()) darComando(p, id);
                    return 1;
                }))
                .then(Commands.literal("dar")
                    .then(Commands.argument("item", StringArgumentType.word()).executes(c -> {
                        ServerPlayer p = c.getSource().getPlayerOrException();
                        String id = StringArgumentType.getString(c, "item");
                        if (id.equals("bussola")) p.getInventory().add(criar(Items.COMPASS, "bussola", "Bússola Lendária"));
                        else if (id.equals("relogio")) p.getInventory().add(criar(Items.CLOCK, "relogio", "Relógio Lendário"));
                        else if (DEFS.containsKey(id)) darComando(p, id);
                        else p.sendSystemMessage(Component.literal("Itens: bussola, relogio, " + String.join(", ", DEFS.keySet())));
                        return 1;
                    })))
                .then(Commands.literal("disfarce")
                    .then(Commands.argument("nick", StringArgumentType.word()).executes(c -> {
                        ServerPlayer p = c.getSource().getPlayerOrException();
                        String nick = StringArgumentType.getString(c, "nick");
                        for (ServerPlayer o : outros(c.getSource().getServer(), p))
                            if (Disfarce.nome(o).equalsIgnoreCase(nick)) {
                                Disfarce.virar(p, o);
                                return 1;
                            }
                        p.sendSystemMessage(Component.literal("Esse jogador não está online."));
                        return 0;
                    })))
        ));

        UseItemCallback.EVENT.register((player, world, hand) -> {
            String tipo = tipo(player.getItemInHand(hand));
            if (tipo.isEmpty() || ARMADURA.contains(tipo)) return InteractionResult.PASS;
            if (!world.isClientSide() && player instanceof ServerPlayer p) {
                MinecraftServer server = c(p);
                switch (tipo) {
                    case "bussola" -> trocarAlvo(server, p);
                    case "relogio" -> trocarDisfarce(server, p);
                    case "dragao" -> { if (pronto(p, tipo, 30)) bafo(server, p); }
                    case "escudo" -> { if (pronto(p, tipo, 60)) sonico(server, p); }
                    case "pocao" -> { if (pronto(p, tipo, 40)) nuvem(server, p); }
                    default -> { }
                }
            }
            return InteractionResult.SUCCESS;
        });

        // itens lendarios nao viram bloco nem sao comidos
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            String tipo = tipo(player.getItemInHand(hand));
            if (tipo.isEmpty() || ARMADURA.contains(tipo)) return InteractionResult.PASS;
            return InteractionResult.FAIL;
        });

        // Tridente: fadiga em quem for atingido
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (!world.isClientSide() && player instanceof ServerPlayer p
                    && tipo(p.getMainHandItem()).equals("tridente")) {
                rodar(c(p), "effect give " + entity.getUUID() + " minecraft:mining_fatigue 10 2 true");
            }
            return InteractionResult.PASS;
        });

        // Picareta: nao quebra obsidiana nem netherita
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, be) -> {
            if (!tipo(player.getMainHandItem()).equals("picareta")) return true;
            return !(state.is(Blocks.OBSIDIAN) || state.is(Blocks.ANCIENT_DEBRIS) || state.is(Blocks.NETHERITE_BLOCK));
        });

        // Espada do Cacador: quem morre por ela vira o novo portador
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, fonte) -> {
            if (entity instanceof ServerPlayer vitima && fonte.getEntity() instanceof ServerPlayer matador
                    && tipo(matador.getMainHandItem()).equals("espada")) {
                matador.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                herdeiros.add(vitima.getUUID());
            }
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((antigo, novo, vivo) -> {
            if (herdeiros.remove(novo.getUUID())) darComando(novo, "espada");
        });

        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
            Disfarce.esquecer(handler.getPlayer()));
        // remove o time criado pela versao anterior, que escondia o nick
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
            server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withSuppressedOutput(), "team remove cs4_oculto"));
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
        List<ServerPlayer> lista = outros(server, p);
        String atual = Disfarce.copiando(p);
        int prox = 0;
        for (int n = 0; n < lista.size(); n++)
            if (Disfarce.nome(lista.get(n)).equals(atual)) prox = n + 1;
        if (atual != null && (prox == 0 || prox >= lista.size())) {
            Disfarce.voltar(p);
            p.sendSystemMessage(Component.literal("Disfarce removido."));
        } else if (lista.isEmpty()) {
            p.sendSystemMessage(Component.literal("Não há outro jogador para copiar."));
        } else {
            Disfarce.virar(p, lista.get(prox));
            p.sendSystemMessage(Component.literal("Disfarçado de " + Disfarce.nome(lista.get(prox))));
        }
    }

    private boolean pronto(ServerPlayer p, String chave, int ticksEspera) {
        int agora = c(p).getTickCount();
        UUID k = UUID.nameUUIDFromBytes((p.getUUID() + chave).getBytes());
        Integer ultimo = recarga.get(k);
        if (ultimo != null && ultimo + ticksEspera > agora) return false;
        recarga.put(k, agora);
        return true;
    }

    private static void darComando(ServerPlayer p, String id) {
        Def d = DEFS.get(id);
        MinecraftServer server = c(p);
        String comum = "custom_data={cs4:\"" + id + "\"},custom_name={text:\"" + d.nome()
            + "\",color:\"gold\",bold:true,italic:false},enchantment_glint_override=true" + d.extra();
        String base = "give " + p.getUUID() + " minecraft:" + d.base();
        try {
            server.getCommands().getDispatcher().execute(base + "[" + comum + ",unbreakable={}] 1", server.createCommandSourceStack());
        } catch (Exception e1) {
            try {
                server.getCommands().getDispatcher().execute(base + "[" + comum + "] 1", server.createCommandSourceStack());
            } catch (Exception e2) {
                p.sendSystemMessage(Component.literal("Não consegui criar " + id + ": " + e2.getMessage()));
            }
        }
    }

    private static void rodar(MinecraftServer server, String comando) {
        server.getCommands().performPrefixedCommand(
            server.createCommandSourceStack().withSuppressedOutput(), comando);
    }

    private static String sel(ServerPlayer p) {
        return p.getUUID().toString();
    }

    private static void bafo(MinecraftServer server, ServerPlayer p) {
        String u = sel(p);
        for (int d : new int[] {2, 4, 6}) {
            String pos = "execute as " + u + " at @s anchored eyes positioned ^ ^ ^" + d + " run ";
            rodar(server, pos + "damage @e[distance=..2,type=!item,type=!experience_orb] 4 minecraft:dragon_breath by " + u);
            rodar(server, pos + "particle minecraft:flame ~ ~ ~ 0.4 0.4 0.4 0.02 20");
        }
        rodar(server, "execute as " + u + " at @s run playsound minecraft:entity.ender_dragon.growl player @a ~ ~ ~ 1");
    }

    private static void sonico(MinecraftServer server, ServerPlayer p) {
        String u = sel(p);
        for (int d : new int[] {2, 5, 8, 11, 14}) {
            String pos = "execute as " + u + " at @s anchored eyes positioned ^ ^ ^" + d + " run ";
            rodar(server, pos + "damage @e[distance=..2.5,type=!item,type=!experience_orb] 10 minecraft:sonic_boom by " + u);
            rodar(server, pos + "particle minecraft:sonic_boom ~ ~ ~");
        }
        rodar(server, "execute as " + u + " at @s run playsound minecraft:entity.warden.sonic_boom player @a ~ ~ ~ 2");
    }

    private static void nuvem(MinecraftServer server, ServerPlayer p) {
        rodar(server, "execute as " + sel(p) + " at @s anchored eyes positioned ^ ^ ^5 run summon minecraft:area_effect_cloud ~ ~ ~ "
            + "{Radius:3.0f,Duration:200,potion_contents:{custom_effects:[{id:\"minecraft:blindness\",amplifier:0,duration:200}]}}");
    }

    private static void efeito(MinecraftServer server, ServerPlayer p, String nome, int segundos, int nivel) {
        rodar(server, "effect give " + sel(p) + " minecraft:" + nome + " " + segundos + " " + nivel + " true");
    }

    private void tick(MinecraftServer server) {
        ticks++;
        ServerPlayer gA = null, gB = null;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            String mao = tipo(p.getMainHandItem());
            String cab = tipo(p.getItemBySlot(EquipmentSlot.HEAD));
            String pes = tipo(p.getItemBySlot(EquipmentSlot.FEET));
            if (cab.equals("gemeosA")) gA = p;
            if (cab.equals("gemeosB")) gB = p;

            if (ticks % 10 == 0) {
                // indestrutiveis
                for (EquipmentSlot slot : new EquipmentSlot[] {EquipmentSlot.MAINHAND, EquipmentSlot.HEAD, EquipmentSlot.FEET}) {
                    ItemStack it = p.getItemBySlot(slot);
                    if (!tipo(it).isEmpty() && it.isDamaged()) it.setDamageValue(0);
                }
                if (mao.equals("pena")) efeito(server, p, "levitation", 2, 0);
                if (mao.equals("lampiao")) efeito(server, p, "invisibility", 2, 0);
                if (mao.equals("espada")) efeito(server, p, "bad_omen", 5, 0);
                if (mao.equals("picareta")) efeito(server, p, "haste", 2, 3);
                if (pes.equals("botas")) efeito(server, p, "speed", 2, 2);
                boolean temBatata = false;
                for (int i = 0; i < p.getInventory().getContainerSize(); i++)
                    if (tipo(p.getInventory().getItem(i)).equals("batata")) { temBatata = true; break; }
                if (temBatata) efeito(server, p, "slowness", 2, 4);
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

        // Capacetes dos Gemeos: vida compartilhada
        if (gA != null && gB != null && gA != gB) {
            float ha = gA.getHealth(), hb = gB.getHealth();
            if (!gemeosLigados) {
                gemeosLigados = true;
                vidaGemeos = Math.min(ha, hb);
            } else {
                vidaGemeos += (ha - ultimaA) + (hb - ultimaB);
            }
            vidaGemeos = Math.min(vidaGemeos, Math.min(gA.getMaxHealth(), gB.getMaxHealth()));
            if (vidaGemeos <= 0) {
                rodar(server, "kill " + gA.getUUID());
                rodar(server, "kill " + gB.getUUID());
                gemeosLigados = false;
            } else {
                gA.setHealth(vidaGemeos);
                gB.setHealth(vidaGemeos);
                ultimaA = vidaGemeos;
                ultimaB = vidaGemeos;
            }
        } else {
            gemeosLigados = false;
        }
    }
}
