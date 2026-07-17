package net.duxg.tpvfx;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/**
 * Hieu ung "man hinh quet mau cheo roi hien chu" (screen wipe), thuan
 * vanilla: khong Title cho phan mau (chi entity TextDisplay lam khung mau
 * nen, opacity nen luon 255, chu bi an bang cach to mau chu = mau nen), va
 * CHI dung Title that cho phan chu hien thi trong luc man hinh dang bi che.
 *
 * Cac o mau dung billboard = CENTER (tu dong quay mat ve camera, engine tu
 * lo phan huong nhin - khong can tinh tay quaternion lookAlong nua). Rotation
 * cua transformation chi con dung de xoay nghieng rieng cua o (roll-degrees,
 * mac dinh 45 do) quanh truc Z cuc bo cua o - vi sau khi billboard CENTER da
 * quay mat ve camera, truc Z cuc bo luon huong ve phia nguoi choi, nen xoay
 * quanh Z se cho dung hieu ung "kim cuong" nghieng deu tren man hinh du
 * nguoi choi dang nhin huong nao.
 */
public class WipeEffectManager {

    private final TpVFXPlugin plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    private final Map<String, WipeDefinition> wipes = new HashMap<>();
    private final Map<UUID, WipeSession> sessions = new HashMap<>();

    public WipeEffectManager(TpVFXPlugin plugin) {
        this.plugin = plugin;
    }

    public void reload() {
        wipes.clear();
        ConfigurationSection root = plugin.getConfig().getConfigurationSection("wipes");
        if (root == null) {
            plugin.getLogger().warning("Khong tim thay muc 'wipes' trong config.yml");
            return;
        }

        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) continue;

            int rows = Math.max(1, s.getInt("rows", 5));
            int cols = Math.max(1, s.getInt("cols", 9));
            double tileWidth = s.getDouble("tile-width", 0.35);
            double tileHeight = s.getDouble("tile-height", 0.35);
            double distance = s.getDouble("distance", 1.25);
            float roll = (float) s.getDouble("roll-degrees", 45.0);
            long stagger = Math.max(1, s.getLong("stagger-ticks", 1));
            long hold = Math.max(0, s.getLong("hold-ticks", 30));
            String hex = s.getString("color", "#1a0033");
            int colorRgb = parseHexColor(hex);
            float scaleX = (float) s.getDouble("scale-x", 1.0);
            float scaleY = (float) s.getDouble("scale-y", 1.0);
            double pivotLineHeight = s.getDouble("pivot-line-height", 0.25);
            String filler = s.getString("filler", "a");
            List<String> titleFrames = s.getStringList("title-frames");
            long titleInterval = Math.max(1, s.getLong("title-frame-interval-ticks", 5));
            Sound sound = resolveSound(s.getString("sound"));
            float volume = (float) s.getDouble("volume", 0.6);
            float pitch = (float) s.getDouble("pitch", 1.0);

            wipes.put(id, new WipeDefinition(id, rows, cols, tileWidth, tileHeight, distance, roll,
                    stagger, hold, colorRgb, scaleX, scaleY, filler, titleFrames, titleInterval,
                    sound, volume, pitch, pivotLineHeight));
        }

        plugin.getLogger().info("Da nap " + wipes.size() + " wipe effect.");
    }

    private int parseHexColor(String hex) {
        if (hex == null) return 0x000000;
        String cleaned = hex.startsWith("#") ? hex.substring(1) : hex;
        try {
            return Integer.parseInt(cleaned, 16) & 0xFFFFFF;
        } catch (NumberFormatException ex) {
            plugin.getLogger().warning("Mau khong hop le trong config: " + hex);
            return 0x000000;
        }
    }

    private Sound resolveSound(String key) {
        if (key == null || key.isBlank()) return null;
        String cleaned = key.startsWith("minecraft:") ? key.substring("minecraft:".length()) : key;
        Sound sound = Registry.SOUNDS.get(NamespacedKey.minecraft(cleaned));
        if (sound == null) plugin.getLogger().log(Level.WARNING, "Khong tim thay am thanh: " + key);
        return sound;
    }

    public boolean hasWipe(String id) {
        return wipes.containsKey(id);
    }

    public List<String> wipeIds() {
        return new ArrayList<>(wipes.keySet());
    }

    public WipeDefinition getWipe(String id) {
        return wipes.get(id);
    }

    // =========================================================
    // Chinh sua "advance": tao/xoa wipe, sua tung field, sua tung
    // frame chu (title-frames) rieng le - luu thang xuong config.yml
    // roi reload() lai ngay.
    // =========================================================

    private static final List<String> EDITABLE_FIELDS = List.of(
            "rows", "cols", "tile-width", "tile-height", "distance", "roll-degrees",
            "stagger-ticks", "hold-ticks", "color", "scale-x", "scale-y",
            "pivot-line-height", "filler", "title-frame-interval-ticks",
            "sound", "volume", "pitch"
    );

    public static List<String> editableFields() {
        return EDITABLE_FIELDS;
    }

    /** Tao 1 wipe moi rong (dung toan bo gia tri mac dinh) - false neu id da ton tai. */
    public boolean createWipe(String id) {
        requireValidId(id);
        if (hasWipe(id)) return false;
        plugin.getConfig().createSection("wipes." + id);
        plugin.saveConfig();
        reload();
        return true;
    }

    /** Xoa han 1 wipe khoi config - false neu id khong ton tai. */
    public boolean deleteWipe(String id) {
        if (!hasWipe(id)) return false;
        plugin.getConfig().set("wipes." + id, null);
        plugin.saveConfig();
        reload();
        return true;
    }

    /** Sua 1 thuoc tinh (field) cua 1 wipe, luu xuong config.yml roi reload. */
    public void setField(String id, String field, String rawValue) {
        requireWipe(id);
        String key = field.toLowerCase();
        if (!EDITABLE_FIELDS.contains(key)) {
            throw new IllegalArgumentException("Field '" + field + "' khong hop le. Cac field: "
                    + String.join(", ", EDITABLE_FIELDS));
        }

        String path = "wipes." + id + "." + key;
        switch (key) {
            case "rows", "cols" -> plugin.getConfig().set(path, parseInt(field, rawValue));
            case "stagger-ticks", "hold-ticks", "title-frame-interval-ticks" ->
                    plugin.getConfig().set(path, parseLong(field, rawValue));
            case "tile-width", "tile-height", "distance", "roll-degrees",
                    "scale-x", "scale-y", "pivot-line-height", "volume", "pitch" ->
                    plugin.getConfig().set(path, parseDouble(field, rawValue));
            case "color" -> {
                String cleaned = rawValue.startsWith("#") ? rawValue : "#" + rawValue;
                requireValidHexColor(cleaned);
                plugin.getConfig().set(path, cleaned);
            }
            case "sound" -> plugin.getConfig().set(path,
                    (rawValue.equalsIgnoreCase("none") || rawValue.equalsIgnoreCase("-")) ? null : rawValue);
            case "filler" -> plugin.getConfig().set(path, rawValue);
            default -> throw new IllegalArgumentException("Field '" + field + "' khong ho tro chinh sua.");
        }

        plugin.saveConfig();
        reload();
    }

    public List<String> getFrames(String id) {
        requireWipe(id);
        return new ArrayList<>(plugin.getConfig().getStringList("wipes." + id + ".title-frames"));
    }

    /** Them 1 frame chu moi vao cuoi danh sach title-frames cua 1 wipe. */
    public void addFrame(String id, String text) {
        requireWipe(id);
        List<String> frames = getFrames(id);
        frames.add(text);
        saveFrames(id, frames);
    }

    /** Sua noi dung 1 frame chu theo vi tri (index 0-based). */
    public void setFrame(String id, int index, String text) {
        requireWipe(id);
        List<String> frames = getFrames(id);
        requireFrameIndex(frames, index);
        frames.set(index, text);
        saveFrames(id, frames);
    }

    /** Xoa 1 frame chu theo vi tri (index 0-based). */
    public void removeFrame(String id, int index) {
        requireWipe(id);
        List<String> frames = getFrames(id);
        requireFrameIndex(frames, index);
        frames.remove(index);
        saveFrames(id, frames);
    }

    /** Xoa toan bo frame chu cua 1 wipe (khung mau van giu nguyen). */
    public void clearFrames(String id) {
        requireWipe(id);
        saveFrames(id, new ArrayList<>());
    }

    private void saveFrames(String id, List<String> frames) {
        plugin.getConfig().set("wipes." + id + ".title-frames", frames);
        plugin.saveConfig();
        reload();
    }

    private void requireWipe(String id) {
        if (!hasWipe(id)) {
            throw new IllegalArgumentException("Wipe '" + id + "' khong ton tai. Dung /TpVFX wipe list de xem cac wipe hien co.");
        }
    }

    private void requireValidId(String id) {
        if (id == null || id.isBlank() || !id.matches("[a-zA-Z0-9_-]+")) {
            throw new IllegalArgumentException("Id wipe chi duoc chua chu, so, '_' va '-'.");
        }
    }

    private void requireFrameIndex(List<String> frames, int index) {
        if (index < 0 || index >= frames.size()) {
            throw new IllegalArgumentException("Frame #" + (index + 1) + " khong ton tai (hien co " + frames.size() + " frame).");
        }
    }

    private void requireValidHexColor(String hex) {
        String cleaned = hex.startsWith("#") ? hex.substring(1) : hex;
        try {
            Integer.parseInt(cleaned, 16);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Mau khong hop le: '" + hex + "' (vi du: #1a0033)");
        }
    }

    private int parseInt(String field, String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Gia tri cua '" + field + "' phai la so nguyen: '" + raw + "'");
        }
    }

    private long parseLong(String field, String raw) {
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Gia tri cua '" + field + "' phai la so nguyen: '" + raw + "'");
        }
    }

    private double parseDouble(String field, String raw) {
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Gia tri cua '" + field + "' phai la so thuc: '" + raw + "'");
        }
    }

    public void play(Player player, String wipeId) {
        play(player, wipeId, (DelayedAction) null);
    }

    /**
     * @param onCovered neu khac null, duoc goi DUNG 1 LAN ngay khi man hinh
     *                  bi che kin hoan toan (vua xong pha WIPE_IN, chuyen
     *                  sang HOLD) - dung de thuc hien lan doi vi tri that su
     *                  (vi du: player.teleport() toi dich) NGAY TAI DAY mot
     *                  cach dong bo, roi (neu can) tra ve mot future de tri
     *                  hoan them buoc resyncTiles() (vi du cho xac nhan
     *                  chunk dich da duoc gui toi client). Man hinh se GIU
     *                  NGUYEN trang thai che kin (khong dem hold-ticks,
     *                  khong hien frame chu tiep theo, khong chuyen sang
     *                  WIPE_OUT) cho toi khi CompletableFuture tra ve tu
     *                  onCovered hoan tat. Neu wipeId khong ton tai, hanh
     *                  dong van duoc chay ngay lap tuc de tranh "ket" nguoi
     *                  choi lai.
     */
    public void play(Player player, String wipeId, DelayedAction onCovered) {
        WipeDefinition def = wipes.get(wipeId);
        if (def == null) {
            plugin.getLogger().warning("Wipe '" + wipeId + "' khong ton tai.");
            if (onCovered != null) onCovered.run();
            return;
        }
        play(player, def, onCovered);
    }

    public void play(Player player, WipeDefinition def) {
        play(player, def, (DelayedAction) null);
    }

    public void play(Player player, WipeDefinition def, DelayedAction onCovered) {
        UUID uuid = player.getUniqueId();
        stop(uuid);

        if (def.sound() != null) {
            player.playSound(player.getLocation(), def.sound(), def.volume(), def.pitch());
        }

        WipeSession session = new WipeSession(def);
        session.onCovered = onCovered;
        sessions.put(uuid, session);

        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin,
                () -> tick(player, uuid, session), 0L, 1L);
        session.task = task;
    }

    /**
     * Mot hanh dong duoc goi DUNG 1 LAN ngay khi man hinh da che kin hoan
     * toan. Ky vong hanh dong nay se thuc hien lan "doi vi tri that su" (vi
     * du player.teleport()) MOT CACH DONG BO, TRUOC KHI tra ve - vi ngay sau
     * khi run() tra ve, WipeEffectManager se cap nhat lai frozenLocation
     * (dung cho khoa camera) theo vi tri MOI cua nguoi choi ngay lap tuc.
     * CompletableFuture tra ve CHI con dung de tri hoan them buoc
     * resyncTiles() (spawn lai cac o mau wipe) - vi du cho toi khi co xac
     * nhan chunk dich da thuc su duoc gui toi client (xem TeleportListener#
     * teleportThenConfirmChunk) - man hinh se tiep tuc GIU NGUYEN trang thai
     * che kin (khong dem hold-ticks, khong hien frame chu tiep theo, khong
     * chuyen sang WIPE_OUT) cho toi khi future nay hoan tat.
     */
    @FunctionalInterface
    public interface DelayedAction {
        CompletableFuture<Void> run();
    }

    private enum Phase { WIPE_IN, HOLD, WIPE_OUT, DONE }

    private class WipeSession {
        final WipeDefinition def;
        final Map<Long, TextDisplay> tiles = new HashMap<>(); // key = i*1000+j
        Phase phase = Phase.WIPE_IN;
        int wave = 0;          // song cheo hien tai dang xu ly (0..maxWave)
        long phaseTick = 0;    // so tick da troi qua trong phase hien tai
        int titleFrameIndex = 0;
        BukkitTask task;
        DelayedAction onCovered;   // goi 1 lan khi man hinh vua che kin (WIPE_IN -> HOLD)
        boolean awaitingAction = false; // dang cho onCovered hoan tat - GIU man hinh, khong dem hold-ticks

        // Khoa kha nang di chuyen trong luc man hinh che kin: LUU LAI vi tri
        // + goc nhin (x, y, z, yaw, pitch) tai thoi diem khoa, roi tp lien
        // tuc nguoi choi ve DUNG toa do do moi tick (xem lockMovement() va
        // vong lap snap-back trong tick()) - khong doi gamemode.
        boolean movementLocked = false;
        Location frozenLocation;

        WipeSession(WipeDefinition def) {
            this.def = def;
        }
    }

    private void tick(Player player, UUID uuid, WipeSession session) {
        if (!player.isOnline()) {
            stop(uuid);
            return;
        }

        // Neu dang khoa di chuyen, tp nguoi choi ve DUNG toa do + goc nhin
        // da chup luc khoa TRUOC KHI tinh eye/forward/... cho tick nay, de
        // moi thu (vi tri o mau, huong nhin) luon nhat quan voi trang thai
        // "bi khoa" ngay tu dau tick, khong bi tre 1 tick.
        if (session.movementLocked && session.frozenLocation != null) {
            snapBack(player, session.frozenLocation);
        }

        WipeDefinition def = session.def;
        Location eye = player.getEyeLocation();
        Vector forward = eye.getDirection().normalize();
        Vector worldUp = new Vector(0, 1, 0);
        Vector right = forward.clone().crossProduct(worldUp);
        if (right.lengthSquared() < 1.0E-6) {
            right = new Vector(1, 0, 0);
        }
        right.normalize();
        Vector up = right.clone().crossProduct(forward).normalize();

        Quaternionf rotation = computeRotation(def.rollDegrees());

        switch (session.phase) {
            case WIPE_IN -> {
                if (session.phaseTick % def.staggerTicks() == 0 && session.wave <= def.maxWave()) {
                    spawnWave(player, session, session.wave, eye, forward, right, up, rotation);
                    session.wave++;
                    if (session.wave > def.maxWave()) {
                        session.phase = Phase.HOLD;
                        session.phaseTick = -1; // se +1 ben duoi -> ve 0

                        // Man hinh vua bi che kin hoan toan - khoa kha nang
                        // di chuyen cua nguoi choi (tp lien tuc ve dung 1
                        // toa do + goc nhin) NGAY LUC NAY, tranh truong hop
                        // ho xoay dau/di chuyen linh tinh khien cac o mau
                        // "khong theo kip" (dac biet neu con phai cho load
                        // chunk dich, co the mat vai tick) va ho ra khoang
                        // trong phia sau.
                        lockMovement(player, session);

                        // Day la thoi diem duy nhat chay hanh dong tri hoan
                        // (vi du: cho load xong chunk dich roi moi teleport
                        // that su nguoi choi) - man hinh se GIU NGUYEN trang
                        // thai che kin cho toi khi hanh dong nay bao xong.
                        if (session.onCovered != null) {
                            DelayedAction action = session.onCovered;
                            session.onCovered = null;
                            session.awaitingAction = true;

                            CompletableFuture<Void> future;
                            try {
                                future = action.run();
                                if (future == null) future = CompletableFuture.completedFuture(null);
                            } catch (Exception ex) {
                                plugin.getLogger().log(Level.WARNING, "Loi khi chay hanh dong tri hoan cua wipe", ex);
                                future = CompletableFuture.completedFuture(null);
                            }

                            // QUAN TRONG: action.run() (vi du TeleportListener#
                            // teleportThenConfirmChunk) gio goi player.teleport()
                            // THAT SU MOT CACH DONG BO ngay ben trong no truoc khi
                            // tra ve future - future o day gio CHI con dung de tri
                            // hoan resyncTiles() (cho toi khi co xac nhan chunk da
                            // gui toi client), KHONG con tri hoan ban than lan
                            // teleport nua. Vi vay phai cap nhat frozenLocation ve
                            // vi tri MOI ngay tai day (khong doi future hoan tat) -
                            // neu khong, vong lap khoa di chuyen dau tick() se tp
                            // nham nguoi choi VE LAI vi tri CU (truoc khi teleport)
                            // moi tick cho toi khi future xong, "nuot mat" lan
                            // teleport that su vua xay ra.
                            if (session.movementLocked && player.isOnline()) {
                                session.frozenLocation = player.getLocation().clone();
                            }

                            future.whenComplete((ignored, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                                if (error != null) {
                                    plugin.getLogger().log(Level.WARNING, "Loi khi chay hanh dong tri hoan cua wipe", error);
                                }
                                // Hanh dong (thuong la player.teleport() that
                                // su) da xong - vi tri/world co the da doi
                                // hoan toan, xoa het o cu va spawn lai moi
                                // tai vi tri hien tai (xem ly do o resyncTiles()).
                                if (player.isOnline()) {
                                    resyncTiles(player, session);
                                    // Cap nhat lai lan nua cho chac (phong truong
                                    // hop hanh dong tri hoan thay doi vi tri sau
                                    // lan cap nhat dau tien o tren).
                                    if (session.movementLocked) {
                                        session.frozenLocation = player.getLocation().clone();
                                    }
                                }
                                session.awaitingAction = false;
                                session.phaseTick = -1; // bat dau dem hold-ticks TU LUC NAY
                            }));
                        }
                    }
                }
            }
            case HOLD -> {
                if (session.awaitingAction) {
                    // Van dang cho hanh dong tri hoan (vd cho load chunk
                    // dich) hoan tat - GIU NGUYEN man hinh che kin, khong
                    // dem hold-ticks, khong hien frame chu tiep theo, khong
                    // chuyen sang WIPE_OUT cho toi khi xong.
                } else {
                    if (session.phaseTick == 0) {
                        showNextTitleFrame(player, session);
                    } else if (!def.titleFrames().isEmpty()
                            && session.phaseTick % def.titleFrameIntervalTicks() == 0) {
                        showNextTitleFrame(player, session);
                    }
                    if (session.phaseTick >= def.holdTicks()) {
                        player.clearTitle();
                        // Sap mo man hinh ra - tra lai kha nang di chuyen
                        // binh thuong cho nguoi choi truoc khi ho thay canh
                        // vat li tro lai.
                        unlockMovement(session);
                        session.phase = Phase.WIPE_OUT;
                        session.wave = def.maxWave();
                        session.phaseTick = -1;
                    }
                }
            }
            case WIPE_OUT -> {
                if (session.phaseTick % def.staggerTicks() == 0 && session.wave >= 0) {
                    despawnWave(session, session.wave);
                    session.wave--;
                    if (session.wave < 0) {
                        session.phase = Phase.DONE;
                    }
                }
            }
            case DONE -> {
                stop(uuid);
                return;
            }
        }

        // Cap nhat vi tri + huong quay cho tat ca o dang hien de bam theo camera
        for (Map.Entry<Long, TextDisplay> entry : session.tiles.entrySet()) {
            int i = (int) (entry.getKey() / 1000L);
            int j = (int) (entry.getKey() % 1000L);
            positionTile(entry.getValue(), session.def, i, j, eye, forward, right, up, rotation);
        }

        session.phaseTick++;
    }

    /**
     * Khoa kha nang di chuyen cua nguoi choi trong luc man hinh dang bi che
     * kin: chup lai DUNG toa do + goc nhin hien tai (x, y, z, yaw, pitch)
     * roi luu vao {@code session.frozenLocation}. Moi tick sau do, mien la
     * con khoa, {@link #tick} se tp nguoi choi ve LAI DUNG vi tri nay
     * ({@link #snapBack}) truoc khi lam bat cu viec gi khac trong tick -
     * khong doi gamemode, chi don gian tp lien tuc de "ghim" ho tai cho,
     * tranh truong hop ho di chuyen/xoay dau linh tinh khien cac o mau
     * "khong theo kip" (dac biet trong luc con phai cho load chunk dich, co
     * the mat vai tick).
     */
    private void lockMovement(Player player, WipeSession session) {
        if (session.movementLocked) return;
        if (!plugin.getConfig().getBoolean("settings.lock-camera", true)) return;

        session.frozenLocation = player.getLocation().clone();
        session.movementLocked = true;
    }

    /** Bo khoa - tu tick sau, nguoi choi duoc tu do di chuyen/xoay dau lai binh thuong. */
    private void unlockMovement(WipeSession session) {
        session.movementLocked = false;
        session.frozenLocation = null;
    }

    /**
     * Tp nguoi choi ve DUNG {@code target} (x, y, z, yaw, pitch) - dung de
     * "ghim" nguoi choi tai cho moi tick trong luc bi khoa di chuyen. Danh
     * dau UUID vao {@code plugin.getInternalTeleports()} truoc khi goi de
     * TeleportListener bo qua PlayerTeleportEvent nay (khong xu ly/huy lai
     * lan nua, tranh vong lap).
     */
    private void snapBack(Player player, Location target) {
        UUID uuid = player.getUniqueId();
        Set<UUID> internal = plugin.getInternalTeleports();
        internal.add(uuid);
        try {
            player.teleport(target);
        } finally {
            internal.remove(uuid);
        }
    }

    /**
     * Xoa toan bo o hien co roi spawn lai TOAN BO luoi (tat ca wave tu 0 den
     * maxWave, vi ham nay chi duoc goi dung luc man hinh dang che kin hoan
     * toan) tai vi tri/world HIEN TAI cua nguoi choi.
     *
     * Dung sau khi mot teleport that su xay ra giua luc dang phat hieu ung -
     * KHONG duoc "di chuyen" (teleport) cac o entity cu sang vi tri moi, vi
     * neu do la mot cu teleport xa (khac world, hoac vao vung dat chua tung
     * duoc gui toi client), server phai GUI chunk moi cho client TRUOC KHI
     * client chiu ve bat ky entity nao trong chunk do - neu goi
     * entity.teleport() ngay, goi tin cap nhat vi tri co the toi truoc goi
     * tin chunk (hoac chunk chua kip gui) va bi client AM THAM BO QUA, khien
     * o "bien mat" vinh vien (dung trieu chung nguoi dung bao). Spawn lai tu
     * dau bang World#spawn() thay vi teleport().
     *
     * Ham nay chi duoc goi SAU KHI TeleportListener da nhan duoc xac nhan
     * that (PlayerChunkLoadEvent, hoac het thoi gian cho fallback) rang
     * chunk dich da duoc gui/co the coi la san sang o phia client - xem
     * TeleportListener#teleportThenConfirmChunk - nen luc nay spawn entity
     * moi la an toan.
     */
    private void resyncTiles(Player player, WipeSession session) {
        for (TextDisplay tile : session.tiles.values()) {
            if (tile.isValid()) tile.remove();
        }
        session.tiles.clear();

        WipeDefinition def = session.def;
        Location eye = player.getEyeLocation();
        Vector forward = eye.getDirection().normalize();
        Vector worldUp = new Vector(0, 1, 0);
        Vector right = forward.clone().crossProduct(worldUp);
        if (right.lengthSquared() < 1.0E-6) {
            right = new Vector(1, 0, 0);
        }
        right.normalize();
        Vector up = right.clone().crossProduct(forward).normalize();
        Quaternionf rotation = computeRotation(def.rollDegrees());

        for (int wave = 0; wave <= def.maxWave(); wave++) {
            spawnWave(player, session, wave, eye, forward, right, up, rotation);
        }
    }

    private void spawnWave(Player player, WipeSession session, int wave, Location eye,
                            Vector forward, Vector right, Vector up, Quaternionf rotation) {
        WipeDefinition def = session.def;
        for (int i = 0; i < def.cols(); i++) {
            for (int j = 0; j < def.rows(); j++) {
                if (i + j != wave) continue;
                long key = i * 1000L + j;
                if (session.tiles.containsKey(key)) continue;
                TextDisplay tile = spawnTile(player, def, eye, forward, right, up, rotation, i, j);
                session.tiles.put(key, tile);
            }
        }
    }

    private void despawnWave(WipeSession session, int wave) {
        WipeDefinition def = session.def;
        for (int i = 0; i < def.cols(); i++) {
            for (int j = 0; j < def.rows(); j++) {
                if (i + j != wave) continue;
                long key = i * 1000L + j;
                TextDisplay tile = session.tiles.remove(key);
                if (tile != null && tile.isValid()) tile.remove();
            }
        }
    }

    /**
     * TextDisplay khong transform thi vi tri dai dien CANH DUOI CHINH GIUA
     * chu (khong phai tam hinh hoc) - theo Minecraft Wiki. Vi Transformation
     * ap dung translation SAU CUNG (sau left_rotation*scale), muon tam hinh
     * hoc cua o (o local, truoc xoay, la diem (0, H/2, 0) voi H = chieu cao 1
     * dong chu da nhan scale) trung voi entity Location (nghia la trung tam
     * o luoi ta tinh), thi translation phai bang -(rotation xoay diem do).
     */
    private Vector3f computePivotTranslation(Quaternionf rotation, WipeDefinition def) {
        float halfHeight = (float) (def.pivotLineHeight() * def.scaleY() / 2.0);
        Vector3f localCenter = new Vector3f(0f, halfHeight, 0f);
        Vector3f rotatedCenter = rotation.transform(new Vector3f(localCenter));
        return new Vector3f(-rotatedCenter.x, -rotatedCenter.y, -rotatedCenter.z);
    }

    private TextDisplay spawnTile(Player player, WipeDefinition def, Location eye,
                                   Vector forward, Vector right, Vector up, Quaternionf rotation,
                                   int i, int j) {
        Location loc = tileLocation(def, eye, forward, right, up, i, j);
        Color bg = Color.fromARGB(255, (def.colorRgb() >> 16) & 0xFF,
                (def.colorRgb() >> 8) & 0xFF, def.colorRgb() & 0xFF); // opacity nen luon 255
        Vector3f pivotTranslation = computePivotTranslation(rotation, def);

        TextDisplay tile = player.getWorld().spawn(loc, TextDisplay.class, td -> {
            td.setBillboard(Display.Billboard.CENTER); // tu dong quay mat ve camera
            td.setDefaultBackground(false);
            td.setBackgroundColor(bg);
            td.setSeeThrough(false);
            td.setShadowed(false);
            td.setPersistent(false);
            td.setInvulnerable(true);
            td.setVisibleByDefault(false);
            td.setViewRange(1.0f);
            td.setTeleportDuration(0);
            // LUU Y: KHONG dat teleportDuration > 0 o day. O nay phai bam
            // CHINH XAC vao tam ngam (crosshair) moi tick, ma vi tri tam
            // ngam thay doi ngay lap tuc khi nguoi choi xoay camera. Neu
            // dat teleportDuration > 0 (nhu ban truoc: 2), client se NOI
            // SUY (truot) tu vi tri cu sang vi tri moi trong vai tick thay
            // vi dat ngay - nghia la moi khi nguoi choi xoay dau, o se bi
            // "tre" theo huong cu trong khoang thoi gian do -> nhin thay
            // ca khoi bi LECH TAM so voi crosshair (dung y trieu chung
            // trong anh bao loi). Vi day la cap nhat 20 lan/giay bam sat
            // camera (khong phai di chuyen nhan vat trong khong gian), snap
            // tuc thi (0) khong gay giat hinh dang ke - chi co the hoi
            // "bam" nhe o toc do 20fps thay vi truot muot, doi lai luon
            // dung tam 100%.
            // (Display#setInterpolationDuration()/setInterpolationDelay()
            // tren TextDisplay van con bug rieng - Paper issue #8990 - nen
            // KHONG dung 2 ham do, nhung day la chuyen khac voi
            // teleportDuration o tren.)

            // Chu bi an bang cach to mau chu TRUNG mau nen (dung ky thuat
            // giong lenh /holo setline ban dung lam vi du) thay vi opacity 0,
            // dung nhu ban yeu cau.
            TextColor matchColor = TextColor.color(def.colorRgb());
            Component invisibleText = Component.text(def.filler()).color(matchColor);
            td.text(invisibleText);

            td.setTransformation(new Transformation(
                    pivotTranslation,
                    rotation,
                    new Vector3f(def.scaleX(), def.scaleY(), 1f),
                    new Quaternionf()
            ));
        });
        player.showEntity(plugin, tile);
        return tile;
    }

    private void positionTile(TextDisplay tile, WipeDefinition def, int i, int j, Location eye,
                               Vector forward, Vector right, Vector up, Quaternionf rotation) {
        Location loc = tileLocation(def, eye, forward, right, up, i, j);
        tile.teleport(loc);
        Vector3f pivotTranslation = computePivotTranslation(rotation, def);
        Transformation t = tile.getTransformation();
        tile.setTransformation(new Transformation(
                pivotTranslation, rotation, t.getScale(), t.getRightRotation()));
    }

    private Location tileLocation(WipeDefinition def, Location eye, Vector forward,
                                   Vector right, Vector up, int i, int j) {
        double offsetX = (i - (def.cols() - 1) / 2.0) * def.tileWidth();
        double offsetY = ((def.rows() - 1) / 2.0 - j) * def.tileHeight();
        return eye.clone()
                .add(forward.clone().multiply(def.distance()))
                .add(right.clone().multiply(offsetX))
                .add(up.clone().multiply(offsetY));
    }

    /**
     * Billboard CENTER da tu quay mat o ve phia camera, nen o day chi can
     * xoay nghieng rieng (roll-degrees) quanh truc Z cuc bo de tao hieu ung
     * "kim cuong" - khong can tinh lookAlong theo forward/up nua.
     */
    private Quaternionf computeRotation(float rollDegrees) {
        return new Quaternionf().rotateZ((float) Math.toRadians(rollDegrees));
    }

    private void showNextTitleFrame(Player player, WipeSession session) {
        List<String> frames = session.def.titleFrames();
        if (frames.isEmpty()) return;
        if (session.titleFrameIndex >= frames.size()) session.titleFrameIndex = frames.size() - 1;
        Component text = miniMessage.deserialize(frames.get(session.titleFrameIndex));
        Title title = Title.title(text, Component.empty(),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(session.def.titleFrameIntervalTicks() * 50 + 50), Duration.ZERO));
        player.showTitle(title);
        if (session.titleFrameIndex < frames.size() - 1) session.titleFrameIndex++;
    }

    public void stop(UUID uuid) {
        WipeSession session = sessions.remove(uuid);
        if (session == null) return;
        if (session.task != null) session.task.cancel();
        session.tiles.values().forEach(t -> {
            if (t.isValid()) t.remove();
        });

        // Neu session bi dung dot ngot trong luc dang khoa di chuyen (nguoi
        // choi thoat game, plugin bi disable, wipe khac de len...), chi can
        // tat co day - khong doi gamemode/spawn entity nao nen khong co gi
        // phai don dep them, nguoi choi tu dong di chuyen lai binh thuong
        // ngay tu tick ke tiep (khong con ai tp ho ve nua).
        session.movementLocked = false;
        session.frozenLocation = null;
    }

    public void stopAll() {
        new ArrayList<>(sessions.keySet()).forEach(this::stop);
    }
}
