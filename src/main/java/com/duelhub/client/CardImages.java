package com.duelhub.client;

import com.duelhub.DuelHub;
import com.duelhub.data.CardDb;
import com.duelhub.data.DataManager;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * Card pictures from YGOPRODeck, downloaded once per card into &lt;game&gt;/duelhub/pics and kept there.
 * Download and decoding run on background threads; only the upload to the GPU happens on the render
 * thread, a few per frame. A limited number of textures stay loaded (least recently used are released).
 */
public final class CardImages {
    public enum Size {
        SMALL("cards_small", "small", 168, 246, 320), BIG("cards", "big", 421, 614, 12);
        final String remote, folder; final int w, h, keep;
        Size(String remote, String folder, int w, int h, int keep) { this.remote = remote; this.folder = folder; this.w = w; this.h = h; this.keep = keep; }
    }

    public static final ResourceLocation BACK = ResourceLocation.fromNamespaceAndPath(DuelHub.MODID, "textures/gui/card_back.png");
    private static final int UPLOADS_PER_FRAME = 4;

    private final DataManager data;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private final ExecutorService workers = Executors.newFixedThreadPool(3, r -> { Thread t = new Thread(r, "duelhub-pictures"); t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); return t; });
    private final Semaphore downloads = new Semaphore(3); // gentle on YGOPRODeck
    private final Map<String, ResourceLocation> loaded = new LinkedHashMap<>(64, 0.75f, true); // access order = LRU
    private final Set<String> pending = ConcurrentHashMap.newKeySet();
    private final Set<String> missing = ConcurrentHashMap.newKeySet();
    private final ConcurrentLinkedQueue<Object[]> ready = new ConcurrentLinkedQueue<>(); // [key, NativeImage]

    public CardImages(DataManager data) { this.data = data; }

    private static String key(Size s, int code) { return s.folder + code; }

    /** The texture for a card, or null while it is being fetched (draw a placeholder meanwhile). Render thread only. */
    public ResourceLocation get(int code, Size size) {
        if (code <= 0) return null;
        String k = key(size, code);
        ResourceLocation id = loaded.get(k);
        if (id != null || missing.contains(k)) return id;
        if (pending.add(k)) workers.execute(() -> fetch(code, size, k));
        return null;
    }

    /** Called once per frame: moves decoded pictures to the GPU and releases old ones. */
    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        for (int i = 0; i < UPLOADS_PER_FRAME; i++) {
            Object[] item = ready.poll();
            if (item == null) break;
            String k = (String) item[0];
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(DuelHub.MODID, "card/" + k);
            mc.getTextureManager().register(id, new DynamicTexture((NativeImage) item[1]));
            loaded.put(k, id);
            pending.remove(k);
        }
        trim(Size.SMALL); trim(Size.BIG);
    }

    private void trim(Size s) {
        int n = 0;
        for (String k : loaded.keySet()) if (k.startsWith(s.folder)) n++;
        if (n <= s.keep) return;
        ArrayDeque<String> drop = new ArrayDeque<>();
        for (String k : loaded.keySet()) { if (n - drop.size() <= s.keep) break; if (k.startsWith(s.folder)) drop.add(k); }
        for (String k : drop) Minecraft.getInstance().getTextureManager().release(loaded.remove(k));
    }

    private void fetch(int code, Size size, String k) {
        try {
            CardDb.Card me = data.cards() == null ? null : data.cards().get(code);
            int pic = me != null && me.officialCode != 0 ? me.officialCode : code; // matched pre-release card: the official picture
            Path file = data.dir().resolve("pics").resolve(size.folder).resolve(pic + ".jpg");
            byte[] jpg = null;
            try (var in = CardImages.class.getResourceAsStream("/data/duelhub/art/" + code + ".jpg")) { if (in != null) jpg = in.readAllBytes(); } // an original card
            if (jpg == null && Files.exists(file)) jpg = Files.readAllBytes(file);
            if (jpg == null) jpg = download(pic, size, file);
            if (jpg == null) { // no picture for this printing: try the card it is an alternate of
                CardDb.Card c = data.cards() == null ? null : data.cards().get(code);
                if (c != null && c.alias != 0 && c.alias != code) {
                    Path alt = data.dir().resolve("pics").resolve(size.folder).resolve(c.alias + ".jpg");
                    jpg = Files.exists(alt) ? Files.readAllBytes(alt) : download(c.alias, size, alt);
                }
            }
            if (jpg == null) { missing.add(k); pending.remove(k); return; }
            ready.add(new Object[]{k, decode(jpg, size)});
        } catch (Exception e) {
            DuelHub.LOG.debug("card picture {}: {}", code, e.toString());
            missing.add(k); pending.remove(k);
        }
    }

    private byte[] download(int code, Size size, Path file) throws Exception {
        downloads.acquire();
        try {
            HttpRequest r = HttpRequest.newBuilder(URI.create("https://images.ygoprodeck.com/images/" + size.remote + "/" + code + ".jpg"))
                    .header("User-Agent", DataManager.USER_AGENT).timeout(Duration.ofSeconds(30)).GET().build();
            HttpResponse<byte[]> res = http.send(r, HttpResponse.BodyHandlers.ofByteArray());
            if (res.statusCode() != 200 || res.body().length < 100) return null;
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".part");
            Files.write(tmp, res.body());
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Thread.sleep(120); // at most a few requests per second
            return res.body();
        } finally { downloads.release(); }
    }

    /** JPG -> NativeImage (Minecraft only reads PNG), scaled to the size the screen draws. */
    private static NativeImage decode(byte[] jpg, Size size) throws Exception {
        BufferedImage src = ImageIO.read(new ByteArrayInputStream(jpg));
        if (src == null) throw new IllegalArgumentException("not an image");
        BufferedImage img = src;
        if (src.getWidth() != size.w || src.getHeight() != size.h) {
            img = new BufferedImage(size.w, size.h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(src, 0, 0, size.w, size.h, null);
            g.dispose();
        }
        NativeImage out = new NativeImage(size.w, size.h, false);
        int[] px = img.getRGB(0, 0, size.w, size.h, null, 0, size.w);
        for (int y = 0; y < size.h; y++) for (int x = 0; x < size.w; x++) {
            int argb = px[y * size.w + x];
            int abgr = 0xFF000000 | ((argb & 0xFF) << 16) | (argb & 0xFF00) | ((argb >> 16) & 0xFF);
            out.setPixelRGBA(x, y, abgr);
        }
        return out;
    }

    public void close() {
        workers.shutdownNow();
        for (ResourceLocation id : loaded.values()) Minecraft.getInstance().getTextureManager().release(id);
        loaded.clear();
        Object[] item;
        while ((item = ready.poll()) != null) ((NativeImage) item[1]).close();
    }
}
