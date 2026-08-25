package dev.torchlight;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class TorchlightPlugin extends JavaPlugin {

    private final Map<Material, Integer> lightItems = new EnumMap<>(Material.class);
    private final Set<String> disabledWorlds = new HashSet<>();
    /** Currently placed light blocks, keyed by owner (player/item uuid). */
    private final Map<UUID, Location> active = new HashMap<>();
    private final Set<UUID> optedOut = new HashSet<>();
    private boolean droppedItems = true;
    private File optOutFile;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        optOutFile = new File(getDataFolder(), "optout.yml");
        loadOptOuts();
        long interval = Math.max(1, getConfig().getLong("update-interval", 2));
        getServer().getScheduler().runTaskTimer(this, this::tick, interval, interval);
        getLogger().info("Torchlight " + getDescription().getVersion() + " enabled — "
                + lightItems.size() + " light items.");
    }

    @Override
    public void onDisable() {
        // Remove every light we own so nothing lingers after unload.
        for (Location loc : active.values()) removeLight(loc);
        active.clear();
    }

    private void loadSettings() {
        reloadConfig();
        lightItems.clear();
        ConfigurationSection items = getConfig().getConfigurationSection("items");
        if (items != null) {
            for (String key : items.getKeys(false)) {
                try {
                    Material m = Material.valueOf(key.toUpperCase(Locale.ROOT));
                    int level = Math.min(15, Math.max(1, items.getInt(key)));
                    lightItems.put(m, level);
                } catch (IllegalArgumentException e) {
                    getLogger().warning("Unknown material in config: " + key);
                }
            }
        }
        droppedItems = getConfig().getBoolean("dropped-items", true);
        disabledWorlds.clear();
        getConfig().getStringList("disabled-worlds")
                .forEach(w -> disabledWorlds.add(w.toLowerCase(Locale.ROOT)));
    }

    private void loadOptOuts() {
        optedOut.clear();
        if (!optOutFile.exists()) return;
        for (String s : YamlConfiguration.loadConfiguration(optOutFile).getStringList("opted-out")) {
            try {
                optedOut.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void saveOptOuts() {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("opted-out", optedOut.stream().map(UUID::toString).toList());
        try {
            yml.save(optOutFile);
        } catch (IOException e) {
            getLogger().warning("Could not save optout.yml: " + e.getMessage());
        }
    }

    private void tick() {
        Set<UUID> seen = new HashSet<>();

        for (Player player : getServer().getOnlinePlayers()) {
            if (optedOut.contains(player.getUniqueId())) continue;
            if (disabledWorlds.contains(player.getWorld().getName().toLowerCase(Locale.ROOT))) continue;
            if (!player.hasPermission("torchlight.use")) continue;
            int level = Math.max(
                    levelOf(player.getInventory().getItemInMainHand().getType()),
                    levelOf(player.getInventory().getItemInOffHand().getType()));
            if (level > 0 && !player.isDead()) {
                seen.add(player.getUniqueId());
                moveLight(player.getUniqueId(), player.getEyeLocation(), level);
            }
        }

        if (droppedItems) {
            for (World world : getServer().getWorlds()) {
                if (disabledWorlds.contains(world.getName().toLowerCase(Locale.ROOT))) continue;
                for (Item item : world.getEntitiesByClass(Item.class)) {
                    int level = levelOf(item.getItemStack().getType());
                    if (level > 0) {
                        seen.add(item.getUniqueId());
                        moveLight(item.getUniqueId(), item.getLocation().add(0, 0.5, 0), level);
                    }
                }
            }
        }

        // Extinguish lights whose owner vanished or stopped holding a light item.
        active.entrySet().removeIf(e -> {
            if (!seen.contains(e.getKey())) {
                removeLight(e.getValue());
                return true;
            }
            return false;
        });
    }

    private int levelOf(Material material) {
        Integer level = lightItems.get(material);
        return level == null ? 0 : level;
    }

    private void moveLight(UUID owner, Location target, int level) {
        Block block = target.getBlock();
        // Only place into plain air so we never overwrite anything a player built.
        if (block.getType() != Material.AIR && block.getType() != Material.LIGHT) {
            Block above = block.getRelative(0, 1, 0);
            if (above.getType() != Material.AIR && above.getType() != Material.LIGHT) return;
            block = above;
        }
        Location previous = active.get(owner);
        if (previous != null && previous.getBlock().equals(block)) {
            return; // still in the same spot
        }
        if (previous != null) removeLight(previous);

        Levelled data = (Levelled) Material.LIGHT.createBlockData();
        data.setLevel(level);
        block.setBlockData(data, false);
        active.put(owner, block.getLocation());
    }

    private void removeLight(Location loc) {
        Block block = loc.getBlock();
        if (block.getType() == Material.LIGHT) {
            block.setType(Material.AIR, false);
        }
    }

    @Override
    public boolean onCommand(org.bukkit.command.CommandSender sender, org.bukkit.command.Command cmd,
                             String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("torchlight.reload")) {
                sender.sendMessage(Component.text("[Torchlight] No permission."));
                return true;
            }
            for (Location loc : active.values()) removeLight(loc);
            active.clear();
            loadSettings();
            sender.sendMessage(Component.text("[Torchlight] Reloaded."));
            return true;
        }
        if (sender instanceof Player player) {
            if (optedOut.remove(player.getUniqueId())) {
                sender.sendMessage(Component.text("[Torchlight] Dynamic lights enabled."));
            } else {
                optedOut.add(player.getUniqueId());
                Location prev = active.remove(player.getUniqueId());
                if (prev != null) removeLight(prev);
                sender.sendMessage(Component.text("[Torchlight] Dynamic lights disabled."));
            }
            saveOptOuts();
        } else {
            sender.sendMessage(Component.text("[Torchlight] /torchlight reload — or toggle as a player."));
        }
        return true;
    }
}
