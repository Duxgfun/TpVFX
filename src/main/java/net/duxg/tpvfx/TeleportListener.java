package net.duxg.tpvfx;

import io.papermc.paper.event.packet.PlayerChunkLoadEvent;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * When a player teleports through a command or another plugin, this listener:
 *
 *  1. Cancels the real teleport immediately via {@link PlayerTeleportEvent#setCancelled}.
 *  2. Plays a wipe effect that covers the screen using TextDisplay tiles.
 *  3. Teleports the player to the destination once the screen is fully covered.
 *  4. Waits for a chunk-confirmation event from the client before resyncing the wipe tiles.
 *
 * Other teleport causes such as ENDER_PEARL, CHORUS_FRUIT, NETHER_PORTAL,
 * END_PORTAL, and SPECTATE do not trigger the effect.
 */
public class TeleportListener implements Listener {

    /**
     * Maximum number of ticks to wait for the destination chunk confirmation event
     * before falling back and allowing the effect to continue.
     */
    private static final long CHUNK_CONFIRM_TIMEOUT_TICKS = 20L;

    private final TpVFXPlugin plugin;

    public TeleportListener(TpVFXPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.isCancelled()) return;
        if (!plugin.getConfig().getBoolean("settings.auto-trigger", true)) return;

        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        if (cause != PlayerTeleportEvent.TeleportCause.COMMAND
                && cause != PlayerTeleportEvent.TeleportCause.PLUGIN) {
            return;
        }

        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        // This is a teleport caused by this plugin itself (a real destination
        // teleport or a lock-back teleport while the screen is covered), so it
        // should pass through without being intercepted again.
        Set<UUID> internal = plugin.getInternalTeleports();
        if (internal.contains(uuid)) return;

        Location destination = event.getTo();
        if (destination == null) return;
        Location destinationCopy = destination.clone();

        // Delay the real teleport until the wipe effect has fully covered the screen.
        event.setCancelled(true);

        String wipeId = plugin.getConfig().getString("settings.default-wipe", "screen_transition");

        plugin.getWipeEffectManager().play(player, wipeId, () -> teleportThenConfirmChunk(player, uuid, destinationCopy));
    }

    /**
     * Teleports the player immediately to the destination once the screen is fully covered,
     * then waits for client-side chunk confirmation before resyncing the wipe tiles.
     */
    private CompletableFuture<Void> teleportThenConfirmChunk(Player player, UUID uuid, Location destination) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        World world = destination.getWorld();

        if (world == null || !player.isOnline()) {
            result.complete(null);
            return result;
        }

        teleportInternal(player, uuid, destination);

        if (!player.isOnline()) {
            result.complete(null);
            return result;
        }

        int chunkX = destination.getBlockX() >> 4;
        int chunkZ = destination.getBlockZ() >> 4;

        ChunkConfirmWaiter waiter = new ChunkConfirmWaiter(uuid, world.getUID(), chunkX, chunkZ, result);
        Bukkit.getPluginManager().registerEvents(waiter, plugin);
        Bukkit.getScheduler().runTaskLater(plugin, waiter::completeIfPending, CHUNK_CONFIRM_TIMEOUT_TICKS);

        return result;
    }

    private void teleportInternal(Player player, UUID uuid, Location destination) {
        Set<UUID> internal = plugin.getInternalTeleports();
        internal.add(uuid);
        try {
            player.teleport(destination);
        } finally {
            internal.remove(uuid);
        }
    }

    /**
     * Waits for one matching {@link PlayerChunkLoadEvent} for the target player,
     * world, and chunk, then unregisters itself and completes the result.
     */
    private class ChunkConfirmWaiter implements Listener {
        private final UUID playerUuid;
        private final UUID worldUuid;
        private final int chunkX;
        private final int chunkZ;
        private final CompletableFuture<Void> result;
        private boolean done = false;

        ChunkConfirmWaiter(UUID playerUuid, UUID worldUuid, int chunkX, int chunkZ, CompletableFuture<Void> result) {
            this.playerUuid = playerUuid;
            this.worldUuid = worldUuid;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.result = result;
        }

        @EventHandler
        public void onChunkLoad(PlayerChunkLoadEvent event) {
            if (done) return;
            if (!event.getPlayer().getUniqueId().equals(playerUuid)) return;
            Chunk chunk = event.getChunk();
            if (!chunk.getWorld().getUID().equals(worldUuid)) return;
            if (chunk.getX() != chunkX || chunk.getZ() != chunkZ) return;
            complete();
        }

        void completeIfPending() {
            if (!done) complete();
        }

        private void complete() {
            done = true;
            HandlerList.unregisterAll(this);
            result.complete(null);
        }
    }
}
