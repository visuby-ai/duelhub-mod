package com.duelhub.client;

import com.duelhub.DuelHub;
import com.duelhub.data.BotDecks;
import com.duelhub.net.DuelNet;
import com.google.gson.JsonObject;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;

/**
 * Development only (-Dduelhub.driver=true; src/dev is not part of the mod file): plays a test client from a file.
 * Lines written to (game folder)/dev-commands.txt run one after another; results go to the log as "DRIVER ...".
 */
final class DevDriver {
    private DevDriver() {}

    private static final ArrayDeque<String> queue = new ArrayDeque<>();
    private static int wait;

    static void install() {
        if (!Boolean.getBoolean("duelhub.driver")) return;
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> tick());
    }

    private static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (wait > 0) { wait--; return; }
        if (queue.isEmpty()) {
            Path f = mc.gameDirectory.toPath().resolve("dev-commands.txt");
            if (!Files.exists(f)) return;
            try { queue.addAll(Files.readAllLines(f)); Files.delete(f); } catch (IOException e) { return; }
        }
        String line = queue.isEmpty() ? "" : queue.poll().trim();
        if (line.isEmpty()) return;
        try { run(mc, line.split(" ", 2)[0], line.contains(" ") ? line.substring(line.indexOf(' ') + 1) : ""); }
        catch (RuntimeException e) { DuelHub.LOG.error("DRIVER failed: {}", line, e); }
    }

    private static void run(Minecraft mc, String cmd, String arg) {
        switch (cmd) {
            case "wait" -> wait = Integer.parseInt(arg);
            case "focuspause" -> mc.options.pauseOnLostFocus = Boolean.parseBoolean(arg);
            case "command" -> mc.player.connection.sendCommand(arg);
            case "table" -> { JsonObject m = new JsonObject(); m.addProperty("t", "tableNear"); PacketDistributor.sendToServer(new DuelNet.ToServer(DuelNet.GSON.toJson(m))); }
            case "sit" -> { var d = deck(); ClientNet.createRoom(d.main(), d.extra(), null, arg.equals("private"), tableNear(mc)); mc.setScreen(null); }
            case "joincode" -> { var d = deck(); ClientNet.joinRoom(null, arg, d.main(), d.extra()); mc.setScreen(null); }
            case "key" -> { if (mc.screen != null) mc.screen.keyPressed(Integer.parseInt(arg), 0, 0); else if (arg.equals("256")) mc.pauseGame(false); }
            case "use" -> KeyMapping.click(mc.options.keyUse.getKey());
            case "attack" -> KeyMapping.click(mc.options.keyAttack.getKey());
            case "walk" -> mc.options.keyUp.setDown(Boolean.parseBoolean(arg));
            case "jump" -> mc.options.keyJump.setDown(Boolean.parseBoolean(arg));
            case "turn" -> mc.player.turn(Double.parseDouble(arg), 0);
            case "auto" -> { if (ClientNet.current() != null) ClientNet.current().auto(); }
            case "concede" -> { if (ClientNet.current() != null) ClientNet.current().concede(); }
            case "screen" -> mc.setScreen(switch (arg) { case "deck" -> new DeckScreen(); case "db" -> new DatabaseScreen(); case "gacha" -> new GachaScreen(); case "online" -> new OnlineScreen(); case "profile" -> new ProfileScreen(); default -> new DuelMenuScreen(); });
            case "deck" -> { if (mc.screen instanceof DeckScreen d) drive(d, arg); }
            case "thai" -> { if (com.duelhub.data.Strings.thai != Boolean.parseBoolean(arg)) ClientSettings.toggleThai(); }
            case "chain" -> ClientSettings.get().chain = ClientSettings.Chain.valueOf(arg);
            case "speed" -> ClientSettings.get().speed = Float.parseFloat(arg);
            case "duel" -> { // duel ai|two
                var ds = BotDecks.build(ClientData.data().cards());
                var c = new com.duelhub.engine.Duel.Config();
                c.main = new int[][]{ds.get(0).main(), ds.get(1).main()}; c.extra = new int[][]{ds.get(0).extra(), ds.get(1).extra()};
                c.bot = new boolean[]{false, arg.equals("ai")}; c.names = new String[]{"P1", "P2"};
                mc.setScreen(new DuelScreen(c, "test", "normal", 0));
            }
            case "click" -> { if (mc.screen != null) { String[] a = arg.split(" "); mc.screen.mouseClicked(Double.parseDouble(a[0]) * mc.screen.width, Double.parseDouble(a[1]) * mc.screen.height, 0); } }
            case "pile" -> { if (mc.screen instanceof DuelScreen d) drive(d, arg); }
            case "nochain" -> { // answer everything but "chain a card?": shows which of those are still asked
                if (mc.screen instanceof DuelScreen d && d.session().snapshot() != null && d.session().snapshot().prompt() != null) {
                    var s = d.session().snapshot();
                    if (s.prompt().type != com.duelhub.engine.Ocg.MSG_SELECT_CHAIN) d.session().auto();
                    else { var e = ChainMode.lastByOpponent(d.session(), s); DuelHub.LOG.info("DRIVER asked turn={} phase={} chain={} after={}", s.turn(), s.phase(), s.chain().size(), e == null ? null : e.kind()); d.session().answer(com.duelhub.engine.Resp.chain(-1)); }
                }
            }
            case "autos" -> { if (mc.screen instanceof DuelScreen d) d.session().auto(); }
            case "state" -> { if (mc.screen instanceof DuelScreen d && d.session().snapshot() != null) { var s = d.session().snapshot(); DuelHub.LOG.info("DRIVER {} turn={} phase={} lp={}/{} names={}/{} prompt={} my={} err={} winner={}", arg, s.turn(), s.phase(), s.players()[0].lp(), s.players()[1].lp(), s.players()[0].name(), s.players()[1].name(), s.prompt() == null ? -1 : s.prompt().type, s.myPrompt(), s.error(), s.winner()); } }
            case "shot" -> Screenshot.grab(mc.gameDirectory, arg + ".png", mc.getMainRenderTarget(), c -> {});
            case "say" -> {
                RemoteSession rs = ClientNet.current();
                var s = rs == null ? null : rs.snapshot();
                DuelHub.LOG.info("DRIVER {} pos={},{},{} rot={},{} screen={} duel={} table={} myPrompt={} winner={} hp={} tables={}", arg,
                        Math.round(mc.player.getX() * 100) / 100.0, Math.round(mc.player.getY() * 100) / 100.0, Math.round(mc.player.getZ() * 100) / 100.0,
                        Math.round(mc.player.getYRot()), Math.round(mc.player.getXRot()), mc.screen == null ? "none" : mc.screen.getClass().getSimpleName(),
                        rs != null, rs != null && rs.table != null, s != null && s.myPrompt(), s == null ? null : s.winner(), mc.player.getHealth(), TableClient.count());
            }
            default -> DuelHub.LOG.warn("DRIVER unknown command {}", cmd);
        }
    }

    private static void drive(DuelScreen d, String what) {
        switch (what) {
            case "grave" -> d.pile = new int[]{0, com.duelhub.engine.Ocg.GRAVE};
            case "extra" -> d.pile = new int[]{0, com.duelhub.engine.Ocg.EXTRA};
            case "settings" -> d.showSettings = !d.showSettings;
            case "draw" -> d.fx.drawNow();
            case "flat" -> DuelScreen.tableView = !DuelScreen.tableView;
            default -> d.pile = null;
        }
    }

    private static void drive(DeckScreen d, String what) {
        switch (what) {
            case "sample" -> d.newSample();
            case "menu" -> d.menuOpen = !d.menuOpen;
            case "filters" -> d.filtersOpen = !d.filtersOpen;
            case "pick" -> { if (!d.results.isEmpty()) { d.showPreview(d.results.get(0).code); d.add(d.results.get(0).code, false); } }
            default -> {}
        }
    }

    private static BotDecks.Deck deck() { return BotDecks.build(ClientData.data().cards()).get(0); }

    private static net.minecraft.core.BlockPos tableNear(Minecraft mc) {
        for (var p : net.minecraft.core.BlockPos.betweenClosed(mc.player.blockPosition().offset(-5, -2, -5), mc.player.blockPosition().offset(5, 2, 5))) {
            var st = mc.level.getBlockState(p);
            if (st.getBlock() instanceof com.duelhub.block.DuelTableBlock && com.duelhub.block.DuelTableBlock.isMaster(st)) return p.immutable();
        }
        return null;
    }
}
