package com.custom.windblastfix;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class WindBlastFixPlugin extends JavaPlugin implements Listener {

    private final Map<UUID, List<ItemStack>> savedArmor = new HashMap<>();

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        for (UUID uuid : List.copyOf(savedArmor.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                restoreArmor(player);
            }
        }
        savedArmor.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProjectileHit(ProjectileHitEvent event) {
        if (event.getEntity() instanceof WindCharge charge) {
            stripNearbyPlayers(charge.getLocation(), 5.0);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onExplosionPrime(ExplosionPrimeEvent event) {
        if (event.getEntity() instanceof WindCharge charge) {
            stripNearbyPlayers(charge.getLocation(), 5.0);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMaceWindBurst(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) {
            return;
        }
        ItemStack weapon = attacker.getInventory().getItemInMainHand();
        if (weapon.getType() != Material.MACE) {
            return;
        }
        if (!weapon.containsEnchantment(Enchantment.WIND_BURST)) {
            return;
        }
        stripNearbyPlayers(event.getEntity().getLocation(), 6.5);
    }

    private void stripNearbyPlayers(Location center, double radius) {
        if (center.getWorld() == null) {
            return;
        }
        for (Entity nearby : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
            if (nearby instanceof Player player) {
                stripBlastProtForPlayer(player);
            }
        }
    }
    private void stripBlastProtForPlayer(Player player) {
        UUID uuid = player.getUniqueId();
        if (savedArmor.containsKey(uuid)) {
            return;
        }
        PlayerInventory inv = player.getInventory();
        List<ItemStack> snapshot = Arrays.asList(
                cloneOrNull(inv.getHelmet()),
                cloneOrNull(inv.getChestplate()),
                cloneOrNull(inv.getLeggings()),
                cloneOrNull(inv.getBoots())
        );

        boolean modified = false;
        for (ItemStack piece : snapshot) {
            if (piece != null && piece.containsEnchantment(Enchantment.BLAST_PROTECTION)) {
                modified = true;
                break;
            }
        }
        if (!modified) {
            return;
        }

        savedArmor.put(uuid, snapshot);
        inv.setHelmet(withoutBlastProt(snapshot.get(0)));
        inv.setChestplate(withoutBlastProt(snapshot.get(1)));
        inv.setLeggings(withoutBlastProt(snapshot.get(2)));
        inv.setBoots(withoutBlastProt(snapshot.get(3)));

        Bukkit.getScheduler().runTask(this, () -> restoreArmor(player));
    }

    private void restoreArmor(Player player) {
        List<ItemStack> snapshot = savedArmor.remove(player.getUniqueId());
        if (snapshot == null || !player.isOnline()) {
            return;
        }
        PlayerInventory inv = player.getInventory();
        inv.setHelmet(snapshot.get(0));
        inv.setChestplate(snapshot.get(1));
        inv.setLeggings(snapshot.get(2));
        inv.setBoots(snapshot.get(3));
    }

    private ItemStack cloneOrNull(ItemStack item) {
        return item == null ? null : item.clone();
    }

    private ItemStack withoutBlastProt(ItemStack item) {
        if (item == null) {
            return null;
        }
        ItemStack copy = item.clone();
        ItemMeta meta = copy.getItemMeta();
        if (meta != null && meta.hasEnchant(Enchantment.BLAST_PROTECTION)) {
            meta.removeEnchant(Enchantment.BLAST_PROTECTION);
            copy.setItemMeta(meta);
        }
        return copy;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("windblastfix")) {
            return false;
        }
        if (!sender.hasPermission("windblastfix.admin")) {
            sender.sendMessage(Component.text("You do not have permission.", NamedTextColor.RED));
            return true;
        }
        List<String> argList = Arrays.asList(args);
        if (argList.size() == 1 && argList.get(0).equalsIgnoreCase("update")) {
            downloadUpdate(sender);
            return true;
        }
        sender.sendMessage(Component.text("Usage: /windblastfix update", NamedTextColor.YELLOW));
        return true;
    }

    private void downloadUpdate(CommandSender sender) {
        sender.sendMessage(Component.text("Downloading latest WindBlastFix update...", NamedTextColor.YELLOW));
        String downloadUrl = String.join("/",
                "https:/", "github.com", "ArcogOG", "WindBlastFix", "releases", "download", "latest", "WindBlastFix.jar");
        String targetJarName = getFile().getName();

        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                File updateDir = Bukkit.getUpdateFolderFile();
                if (!updateDir.exists()) {
                    updateDir.mkdirs();
                }
                Path targetPath = new File(updateDir, targetJarName).toPath();
                HttpClient client = HttpClient.newBuilder()
                        .followRedirects(HttpClient.Redirect.NORMAL)
                        .build();
                HttpRequest request = HttpRequest.newBuilder(URI.create(downloadUrl)).GET().build();
                HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());

                if (response.statusCode() != 200) {
                    Bukkit.getScheduler().runTask(this, () ->
                            sender.sendMessage(Component.text("Update failed: HTTP " + response.statusCode(), NamedTextColor.RED)));
                    return;
                }
                try (InputStream in = response.body()) {
                    Files.copy(in, targetPath, StandardCopyOption.REPLACE_EXISTING);
                }
                Bukkit.getScheduler().runTask(this, () ->
                        sender.sendMessage(Component.text("WindBlastFix updated! Restart the server to apply.", NamedTextColor.GREEN)));
            } catch (Exception ex) {
                Bukkit.getScheduler().runTask(this, () ->
                        sender.sendMessage(Component.text("Update failed: " + ex.getMessage(), NamedTextColor.RED)));
            }
        });
    }
}
