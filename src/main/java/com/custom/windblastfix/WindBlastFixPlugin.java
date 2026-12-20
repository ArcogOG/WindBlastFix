package com.custom.windblastfix;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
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
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.ItemStack;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class WindBlastFixPlugin extends JavaPlugin implements Listener {

    private record SavedResistance(double baseValue, List<AttributeModifier> modifiers) {}

    private final Map<UUID, SavedResistance> activeOverrides = new HashMap<>();

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        for (UUID uuid : List.copyOf(activeOverrides.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                restoreResistance(player);
            }
        }
        activeOverrides.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProjectileHit(ProjectileHitEvent event) {
        if (event.getEntity() instanceof WindCharge charge) {
            neutralizeNearby(charge.getLocation(), 6.0);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onExplosionPrime(ExplosionPrimeEvent event) {
        if (event.getEntity() instanceof WindCharge charge) {
            neutralizeNearby(charge.getLocation(), 6.0);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (event.getEntity() instanceof WindCharge charge) {
            neutralizeNearby(charge.getLocation(), 6.0);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player victim && event.getDamageSource().getCausingEntity() instanceof WindCharge) {
            zeroExplosionKnockbackResistance(victim);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof WindCharge) {
            if (event.getEntity() instanceof Player victim) {
                zeroExplosionKnockbackResistance(victim);
            }
            return;
        }
        if (event.getDamager() instanceof Player attacker) {
            ItemStack weapon = attacker.getInventory().getItemInMainHand();
            if (weapon.getType() == Material.MACE && weapon.containsEnchantment(Enchantment.WIND_BURST)) {
                neutralizeNearby(event.getEntity().getLocation(), 7.0);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityKnockback(EntityKnockbackEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        EntityKnockbackEvent.Cause cause = event.getCause();
        if (cause == EntityKnockbackEvent.Cause.EXPLOSION || cause == EntityKnockbackEvent.Cause.ENTITY_ATTACK) {
            if (activeOverrides.containsKey(victim.getUniqueId())) {
                zeroExplosionKnockbackResistance(victim);
            }
        }
    }

    private void neutralizeNearby(Location center, double radius) {
        if (center.getWorld() == null) {
            return;
        }
        for (Entity nearby : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
            if (nearby instanceof Player player) {
                zeroExplosionKnockbackResistance(player);
            }
        }
    }

    private void zeroExplosionKnockbackResistance(Player player) {
        AttributeInstance attr = player.getAttribute(Attribute.EXPLOSION_KNOCKBACK_RESISTANCE);
        if (attr == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (!activeOverrides.containsKey(uuid)) {
            List<AttributeModifier> existing = new ArrayList<>(attr.getModifiers());
            activeOverrides.put(uuid, new SavedResistance(attr.getBaseValue(), existing));
            Bukkit.getScheduler().runTask(this, () -> restoreResistance(player));
        }
        attr.setBaseValue(0.0);
        for (AttributeModifier mod : List.copyOf(attr.getModifiers())) {
            attr.removeModifier(mod);
        }
    }

    private void restoreResistance(Player player) {
        SavedResistance saved = activeOverrides.remove(player.getUniqueId());
        if (saved == null || !player.isOnline()) {
            return;
        }
        AttributeInstance attr = player.getAttribute(Attribute.EXPLOSION_KNOCKBACK_RESISTANCE);
        if (attr == null) {
            return;
        }
        attr.setBaseValue(saved.baseValue());
        for (AttributeModifier mod : List.copyOf(attr.getModifiers())) {
            attr.removeModifier(mod);
        }
        for (AttributeModifier mod : saved.modifiers()) {
            attr.addModifier(mod);
        }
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
