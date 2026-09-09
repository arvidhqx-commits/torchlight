package dev.torchlight;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Waterlogged;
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
    /**
     * Light blocks WE placed, with the number of owners currently standing on each.
     * Two things depend on this: a hand-placed light block is never touched (it belongs
     * to whoever built it), and a block shared by two owners survives the first one leaving.
     */
    private final Map<Location, Integer> owned = new HashMap<>();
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
        owned.clear();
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

    /** Where we may put a light without destroying something that is not ours. */
    private boolean placeable(Block block) {
        Material type = block.getType();
        if (type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR) return true;
        // A light block is only ours if we placed it — a builder's invisible lighting stays.
        if (type == Material.LIGHT) return owned.containsKey(block.getLocation());
        // Water: only a still source. Replacing flowing water would turn it into a source.
        return type == Material.WATER
                && block.getBlockData() instanceof Levelled water && water.getLevel() == 0;
    }

    private void moveLight(UUID owner, Location target, int level) {
        Block block = target.getBlock();
        if (!placeable(block)) {
            Block above = block.getRelative(0, 1, 0);
            if (!placeable(above)) {
                dropLight(owner); // no room here — do not leave the old light hanging behind
                return;
            }
            block = above;
        }
        Location spot = block.getLocation();
        if (spot.equals(active.get(owner)) && block.getType() == Material.LIGHT) {
            raiseLevel(block, level);
            return; // still in the same spot
        }
        dropLight(owner);

        if (block.getType() == Material.LIGHT) {
            raiseLevel(block, level); // shared with another owner: keep the brighter light
        } else {
            boolean water = block.getType() == Material.WATER;
            Levelled data = (Levelled) Material.LIGHT.createBlockData();
            data.setLevel(level);
            // A waterlogged light keeps the water; a plain one would drain it.
            if (water && data instanceof Waterlogged logged) logged.setWaterlogged(true);
            block.setBlockData(data, false);
        }
        owned.merge(spot, 1, Integer::sum);
        active.put(owner, spot);
    }

    private void raiseLevel(Block block, int level) {
        if (block.getBlockData() instanceof Levelled data && data.getLevel() < level) {
            data.setLevel(level);
            block.setBlockData(data, false);
        }
    }

    /** Give up this owner's light. The block only goes away when nobody else needs it. */
    private void dropLight(UUID owner) {
        Location previous = active.remove(owner);
        if (previous != null) removeLight(previous);
    }

    private void removeLight(Location loc) {
        Integer refs = owned.get(loc);
        if (refs == null) return;                              // not ours — never touch it
        if (refs > 1) { owned.put(loc, refs - 1); return; }    // another owner still stands here
        owned.remove(loc);
        Block block = loc.getBlock();
        if (block.getType() != Material.LIGHT) return;
        boolean water = block.getBlockData() instanceof Waterlogged logged && logged.isWaterlogged();
        block.setType(water ? Material.WATER : Material.AIR, false);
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
            owned.clear();
            loadSettings();
            sender.sendMessage(Component.text("[Torchlight] Reloaded."));
            return true;
        }
        if (sender instanceof Player player) {
            if (optedOut.remove(player.getUniqueId())) {
                sender.sendMessage(Component.text("[Torchlight] Dynamic lights enabled."));
            } else {
                optedOut.add(player.getUniqueId());
                dropLight(player.getUniqueId());
                sender.sendMessage(Component.text("[Torchlight] Dynamic lights disabled."));
            }
            saveOptOuts();
        } else {
            sender.sendMessage(Component.text("[Torchlight] /torchlight reload — or toggle as a player."));
        }
        return true;
    }
}
