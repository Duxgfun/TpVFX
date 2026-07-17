package net.duxg.tpvfx;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Handles the plugin commands:
 *
 *  /wipe <player> [wipeId]                            -> manually play a wipe effect (test)
 *
 *  /tpvfx reload                                     -> reload config.yml
 *  /tpvfx wipe list                                  -> list existing wipes
 *  /tpvfx wipe create <id>                           -> create a new wipe with default values
 *  /tpvfx wipe delete <id>                           -> delete a wipe
 *  /tpvfx wipe edit <id> <field> <value>             -> edit a wipe field
 *  /tpvfx wipe frame <id> list                       -> list text frames
 *  /tpvfx wipe frame <id> add <text>                 -> add a new text frame
 *  /tpvfx wipe frame <id> set <index> <text>         -> edit a frame by index
 *  /tpvfx wipe frame <id> remove <index>             -> remove a frame by index
 *  /tpvfx wipe frame <id> clear                      -> clear all frames
 */
public class WipeCommand implements CommandExecutor, TabCompleter {

    private final TpVFXPlugin plugin;

    public WipeCommand(TpVFXPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase()) {
            case "tpvfx" -> handleAdmin(sender, args);
            default -> handleWipeTest(sender, args);
        };
    }

    // ---- /wipe <player> [wipeId] ----

    private boolean handleWipeTest(CommandSender sender, String[] args) {
        if (args.length < 1) {
            sender.sendMessage("§cUsage: /wipe <player> [wipeId]");
            return true;
        }

        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            sender.sendMessage("§cPlayer '" + args[0] + "' is not online.");
            return true;
        }

        String wipeId = args.length >= 2
                ? args[1]
                : plugin.getConfig().getString("settings.default-wipe", "screen_transition");

        if (!plugin.getWipeEffectManager().hasWipe(wipeId)) {
            sender.sendMessage("§cWipe '" + wipeId + "' does not exist. Available wipes: "
                    + String.join(", ", plugin.getWipeEffectManager().wipeIds()));
            return true;
        }

        plugin.getWipeEffectManager().play(target, wipeId);
        sender.sendMessage("§aPlayed wipe '" + wipeId + "' for " + target.getName() + ".");
        return true;
    }

    // ---- /tpvfx ... ----

    private boolean handleAdmin(CommandSender sender, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("reload") && args.length == 1) {
            plugin.reloadConfig();
            plugin.getWipeEffectManager().reload();
            sender.sendMessage("§aReloaded TpVFX config.");
            return true;
        }

        if (args.length >= 1 && args[0].equalsIgnoreCase("wipe")) {
            try {
                return handleWipeAdmin(sender, shift(args));
            } catch (IllegalArgumentException ex) {
                sender.sendMessage("§c" + ex.getMessage());
                return true;
            }
        }

        sender.sendMessage("§cUsage: /tpvfx reload | /tpvfx wipe <list|create|delete|edit|frame> ...");
        return true;
    }

    private boolean handleWipeAdmin(CommandSender sender, String[] args) {
        if (args.length == 0) {
            sender.sendMessage("§cUsage: /tpvfx wipe <list|create|delete|edit|frame> ...");
            return true;
        }

        String sub = args[0].toLowerCase();
        String[] rest = shift(args);

        return switch (sub) {
            case "list" -> wipeList(sender);
            case "create" -> wipeCreate(sender, rest);
            case "delete" -> wipeDelete(sender, rest);
            case "edit" -> wipeEdit(sender, rest);
            case "frame" -> wipeFrame(sender, rest);
            default -> {
                sender.sendMessage("§cUsage: /tpvfx wipe <list|create|delete|edit|frame> ...");
                yield true;
            }
        };
    }

    private boolean wipeList(CommandSender sender) {
        List<String> ids = plugin.getWipeEffectManager().wipeIds();
        sender.sendMessage(ids.isEmpty()
                ? "§eThere are no wipes yet."
                : "§aAvailable wipes: §f" + String.join(", ", ids));
        return true;
    }

    private boolean wipeCreate(CommandSender sender, String[] args) {
        if (args.length < 1) {
            sender.sendMessage("§cUsage: /tpvfx wipe create <id>");
            return true;
        }
        boolean created = plugin.getWipeEffectManager().createWipe(args[0]);
        sender.sendMessage(created
                ? "§aCreated wipe '" + args[0] + "' with default values. Use /tpvfx wipe edit and /tpvfx wipe frame to customize it."
                : "§cWipe '" + args[0] + "' already exists.");
        return true;
    }

    private boolean wipeDelete(CommandSender sender, String[] args) {
        if (args.length < 1) {
            sender.sendMessage("§cUsage: /tpvfx wipe delete <id>");
            return true;
        }
        boolean deleted = plugin.getWipeEffectManager().deleteWipe(args[0]);
        sender.sendMessage(deleted
                ? "§aDeleted wipe '" + args[0] + "'."
                : "§cWipe '" + args[0] + "' does not exist.");
        return true;
    }

    private boolean wipeEdit(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage("§cUsage: /tpvfx wipe edit <id> <field> <value>");
            sender.sendMessage("§7Fields: " + String.join(", ", WipeEffectManager.editableFields()));
            return true;
        }
        String id = args[0];
        String field = args[1];
        String value = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
        plugin.getWipeEffectManager().setField(id, field, value);
        sender.sendMessage("§aUpdated '" + field + "' for wipe '" + id + "' to: " + value);
        return true;
    }

    private boolean wipeFrame(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§cUsage: /tpvfx wipe frame <id> <list|add|set|remove|clear> ...");
            return true;
        }
        String id = args[0];
        String action = args[1].toLowerCase();
        String[] rest = Arrays.copyOfRange(args, 2, args.length);

        switch (action) {
            case "list" -> {
                List<String> frames = plugin.getWipeEffectManager().getFrames(id);
                if (frames.isEmpty()) {
                    sender.sendMessage("§eWipe '" + id + "' has no text frames yet.");
                } else {
                    sender.sendMessage("§aFrames for wipe '" + id + "':");
                    for (int i = 0; i < frames.size(); i++) {
                        sender.sendMessage("§7#" + (i + 1) + " §f" + frames.get(i));
                    }
                }
            }
            case "add" -> {
                if (rest.length < 1) {
                    sender.sendMessage("§cUsage: /tpvfx wipe frame <id> add <text>");
                    return true;
                }
                plugin.getWipeEffectManager().addFrame(id, String.join(" ", rest));
                sender.sendMessage("§aAdded a new frame to wipe '" + id + "'.");
            }
            case "set" -> {
                if (rest.length < 2) {
                    sender.sendMessage("§cUsage: /tpvfx wipe frame <id> set <index> <text>");
                    return true;
                }
                int index = parseFrameIndex(rest[0]);
                String text = String.join(" ", Arrays.copyOfRange(rest, 1, rest.length));
                plugin.getWipeEffectManager().setFrame(id, index, text);
                sender.sendMessage("§aUpdated frame #" + rest[0] + " for wipe '" + id + "'.");
            }
            case "remove" -> {
                if (rest.length < 1) {
                    sender.sendMessage("§cUsage: /tpvfx wipe frame <id> remove <index>");
                    return true;
                }
                int index = parseFrameIndex(rest[0]);
                plugin.getWipeEffectManager().removeFrame(id, index);
                sender.sendMessage("§aRemoved frame #" + rest[0] + " from wipe '" + id + "'.");
            }
            case "clear" -> {
                plugin.getWipeEffectManager().clearFrames(id);
                sender.sendMessage("§aCleared all frames for wipe '" + id + "'.");
            }
            default -> sender.sendMessage("§cUsage: /tpvfx wipe frame <id> <list|add|set|remove|clear> ...");
        }
        return true;
    }

    private int parseFrameIndex(String raw) {
        try {
            int oneBased = Integer.parseInt(raw.trim());
            return oneBased - 1;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Frame index is invalid: '" + raw + "'");
        }
    }

    private String[] shift(String[] args) {
        return args.length <= 1 ? new String[0] : Arrays.copyOfRange(args, 1, args.length);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase();

        if (name.equals("wipe")) {
            if (args.length == 1) {
                return onlinePlayerNames(args[0]);
            }
            if (args.length == 2) {
                return filterStartsWith(plugin.getWipeEffectManager().wipeIds(), args[1]);
            }
            return List.of();
        }

        // /tpvfx ...
        if (args.length == 1) {
            return filterStartsWith(List.of("reload", "wipe"), args[0]);
        }
        if (!args[0].equalsIgnoreCase("wipe")) return List.of();

        if (args.length == 2) {
            return filterStartsWith(List.of("list", "create", "delete", "edit", "frame"), args[1]);
        }

        String sub = args[1].toLowerCase();
        if (args.length == 3 && (sub.equals("delete") || sub.equals("edit") || sub.equals("frame"))) {
            return filterStartsWith(plugin.getWipeEffectManager().wipeIds(), args[2]);
        }
        if (args.length == 4 && sub.equals("edit")) {
            return filterStartsWith(WipeEffectManager.editableFields(), args[3]);
        }
        if (args.length == 4 && sub.equals("frame")) {
            return filterStartsWith(List.of("list", "add", "set", "remove", "clear"), args[3]);
        }
        return List.of();
    }

    private List<String> onlinePlayerNames(String partial) {
        String p = partial.toLowerCase();
        return Bukkit.getOnlinePlayers().stream()
                .map(Player::getName)
                .filter(n -> n.toLowerCase().startsWith(p))
                .collect(Collectors.toList());
    }

    private List<String> filterStartsWith(List<String> options, String partial) {
        String p = partial.toLowerCase();
        return options.stream()
                .filter(o -> o.toLowerCase().startsWith(p))
                .collect(Collectors.toList());
    }
}
