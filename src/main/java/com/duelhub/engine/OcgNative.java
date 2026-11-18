package com.duelhub.engine;

import com.sun.jna.Callback;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/**
 * The card engine (edo9300/ygopro-core, AGPL-3.0) called through JNA, which ships with Minecraft.
 * The library is inside the mod jar (natives/<os>-<arch>/) and copied next to the downloaded card data.
 */
public final class OcgNative {
    private OcgNative() {}

    public interface Lib extends Library {
        void OCG_GetVersion(IntByReference major, IntByReference minor);
        int OCG_CreateDuel(PointerByReference out, DuelOptions options);
        void OCG_DestroyDuel(Pointer duel);
        void OCG_DuelNewCard(Pointer duel, NewCardInfo info);
        void OCG_StartDuel(Pointer duel);
        int OCG_DuelProcess(Pointer duel);
        Pointer OCG_DuelGetMessage(Pointer duel, IntByReference length);
        void OCG_DuelSetResponse(Pointer duel, byte[] buffer, int length);
        int OCG_LoadScript(Pointer duel, byte[] buffer, int length, String name);
        int OCG_DuelQueryCount(Pointer duel, byte team, int location);
        Pointer OCG_DuelQuery(Pointer duel, IntByReference length, QueryInfo info);
        Pointer OCG_DuelQueryLocation(Pointer duel, IntByReference length, QueryInfo info);
    }

    // ---- callbacks the engine calls back into ----
    public interface DataReader extends Callback { void invoke(Pointer payload, int code, Pointer data); }
    public interface DataReaderDone extends Callback { void invoke(Pointer payload, Pointer data); }
    public interface ScriptReader extends Callback { int invoke(Pointer payload, Pointer duel, String name); }
    public interface LogHandler extends Callback { void invoke(Pointer payload, String text, int type); }

    // ---- structs (same field order as ocgapi_types.h) ----
    @Structure.FieldOrder({"code", "alias", "setcodes", "type", "level", "attribute", "race", "attack", "defense", "lscale", "rscale", "link_marker"})
    public static class CardData extends Structure {
        public int code, alias;
        public Pointer setcodes;
        public int type, level, attribute;
        public long race;
        public int attack, defense, lscale, rscale, link_marker;
        public CardData(Pointer p) { super(p); }
    }

    @Structure.FieldOrder({"startingLP", "startingDrawCount", "drawCountPerTurn"})
    public static class Player extends Structure {
        public int startingLP = 8000, startingDrawCount = 5, drawCountPerTurn = 1;
        public static class ByValue extends Player implements Structure.ByValue {}
    }

    @Structure.FieldOrder({"seed", "flags", "team1", "team2", "cardReader", "payload1", "scriptReader", "payload2",
            "logHandler", "payload3", "cardReaderDone", "payload4", "enableUnsafeLibraries"})
    public static class DuelOptions extends Structure {
        public long[] seed = new long[4];
        public long flags;
        public Player.ByValue team1 = new Player.ByValue(), team2 = new Player.ByValue();
        public DataReader cardReader;
        public Pointer payload1;
        public ScriptReader scriptReader;
        public Pointer payload2;
        public LogHandler logHandler;
        public Pointer payload3;
        public DataReaderDone cardReaderDone;
        public Pointer payload4;
        public byte enableUnsafeLibraries;
    }

    @Structure.FieldOrder({"team", "duelist", "code", "con", "loc", "seq", "pos"})
    public static class NewCardInfo extends Structure {
        public byte team, duelist;
        public int code;
        public byte con;
        public int loc, seq, pos;
    }

    @Structure.FieldOrder({"flags", "con", "loc", "seq", "overlay_seq"})
    public static class QueryInfo extends Structure {
        public int flags;
        public byte con;
        public int loc, seq, overlay_seq;
    }

    private static Lib lib;

    /** Loads the engine library once (copied out of the jar into {@code dir}). */
    public static synchronized Lib load(Path dir) throws IOException {
        if (lib != null) return lib;
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT), arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        boolean arm = arch.contains("aarch64") || arch.contains("arm64");
        String folder, file;
        if (os.contains("win")) { folder = "windows-" + (arm ? "arm64" : "x64"); file = "ocgcore.dll"; }
        else if (os.contains("mac")) { folder = "macos-" + (arm ? "arm64" : "x64"); file = "libocgcore.dylib"; }
        else { folder = "linux-" + (arm ? "arm64" : "x64"); file = "libocgcore.so"; }
        Path target = dir.resolve("natives").resolve(folder).resolve(file);
        try (InputStream in = OcgNative.class.getResourceAsStream("/natives/" + folder + "/" + file)) {
            if (in == null) throw new IOException("This computer (" + folder + ") is not supported yet: no card engine library for it in the mod.");
            Files.createDirectories(target.getParent());
            // copy every start (cheap) so a mod update always brings its own engine
            Path tmp = target.resolveSibling(file + ".tmp");
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            try { Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (IOException busy) { Files.deleteIfExists(tmp); if (!Files.exists(target)) throw busy; } // in use by another game instance: keep it
        }
        lib = Native.load(target.toAbsolutePath().toString(), Lib.class);
        IntByReference major = new IntByReference(), minor = new IntByReference();
        lib.OCG_GetVersion(major, minor);
        if (major.getValue() != Ocg.VERSION_MAJOR) throw new IOException("card engine version " + major.getValue() + "." + minor.getValue() + " (expected " + Ocg.VERSION_MAJOR + ".x)");
        return lib;
    }
}
