package ru.nosmiworld.nosminewyear;

import net.md_5.bungee.api.ChatColor;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NosmiNewYear extends JavaPlugin implements CommandExecutor, Listener {

    private static final Pattern HEX = Pattern.compile("&#([A-Fa-f0-9]{6})");
    private static final long REQUIRED_MILLIS = 3600L * 1000L;
    private static final long SEVEN_DAYS_MILLIS = 7L * 86400L * 1000L;

    private Permission perms;
    private Economy econ;
    private File dataFile;
    private YamlConfiguration dataConfig;

    private final Map<UUID, Long> joinTimestamps = new ConcurrentHashMap<>();
    private final Set<UUID> spinning = ConcurrentHashMap.newKeySet();

    private static final Map<String, Integer> RANK_WEIGHTS = Map.ofEntries(
            Map.entry("player", 10), Map.entry("strag", 20), Map.entry("dyavol", 30),
            Map.entry("alhimik", 40), Map.entry("hranitel", 50), Map.entry("magistr", 60),
            Map.entry("feim", 70), Map.entry("nosmik", 80), Map.entry("toper", 90),
            Map.entry("sponsor", 100), Map.entry("media", 110), Map.entry("custom", 120),
            Map.entry("downer", 125), Map.entry("dedmoroz", 125), Map.entry("helper", 130),
            Map.entry("moderator", 140), Map.entry("admin", 150), Map.entry("kurator", 160),
            Map.entry("kuratormedia", 170), Map.entry("owner", 200)
    );

    public record Prize(String id, String title, int chance) {}

    private final Prize[] prizes = new Prize[]{
            new Prize("magistr", "&#FF55FF&lПривилегия Магистр &f(7 дней)", 20),
            new Prize("cases", "&#FFD700&l3 Кейса с Носмиками", 25),
            new Prize("money", "&#55FF55&l450 000 Монет", 35),
            new Prize("nosmiki", "&#FFAA00&l11 111 Носмиков ✪", 20)
    };

    @Override
    public void onEnable() {
        RegisteredServiceProvider<Permission> rspPerm = Bukkit.getServicesManager().getRegistration(Permission.class);
        if (rspPerm != null) perms = rspPerm.getProvider();

        RegisteredServiceProvider<Economy> rspEcon = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rspEcon != null) econ = rspEcon.getProvider();

        loadData();

        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            joinTimestamps.put(p.getUniqueId(), now);
        }

        if (getCommand("ng") != null) {
            getCommand("ng").setExecutor(this);
        }
        Bukkit.getPluginManager().registerEvents(this, this);

        Bukkit.getScheduler().runTaskTimer(this, this::checkExpiredRanks, 100L, 600L);
    }

    @Override
    public void onDisable() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            flushPlaytime(p.getUniqueId(), now);
        }
        saveData();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        joinTimestamps.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
        checkExpiredRanks();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        flushPlaytime(e.getPlayer().getUniqueId(), System.currentTimeMillis());
        saveData();
    }

    private void flushPlaytime(UUID uuid, long now) {
        Long joined = joinTimestamps.remove(uuid);
        if (joined != null && now > joined) {
            long prev = dataConfig.getLong("playtime." + uuid, 0L);
            dataConfig.set("playtime." + uuid, prev + (now - joined));
        }
    }

    private long getTotalPlaytime(UUID uuid) {
        long saved = dataConfig.getLong("playtime." + uuid, 0L);
        Long joined = joinTimestamps.get(uuid);
        if (joined != null) {
            saved += (System.currentTimeMillis() - joined);
        }
        return saved;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Команда доступна только игрокам!");
            return true;
        }

        UUID uuid = p.getUniqueId();
        if (spinning.contains(uuid)) {
            p.sendMessage(color("&#FF5555❄ &cНовогодняя рулетка уже крутится!"));
            return true;
        }

        if (!p.isOp()) {
            if (dataConfig.getBoolean("claimed." + uuid, false)) {
                p.sendMessage(color("&#FF5555❄ &cВы уже забирали новогодний подарок!"));
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return true;
            }

            long played = getTotalPlaytime(uuid);
            if (played < REQUIRED_MILLIS) {
                long leftSec = (REQUIRED_MILLIS - played) / 1000L;
                long mins = leftSec / 60L;
                long secs = leftSec % 60L;
                p.sendMessage(color("&#55FFFF❄ &fЧтобы открыть новогодний подарок, нужно отыграть &#FFD7001 час&f!"));
                p.sendMessage(color("&#55FFFF❄ &7Осталось отыграть: &#FFAA00" + mins + " мин. " + secs + " сек."));
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return true;
            }

            dataConfig.set("claimed." + uuid, true);
            saveData();
        }

        startScreenRoulette(p);
        return true;
    }

    private void startScreenRoulette(Player p) {
        UUID uuid = p.getUniqueId();
        spinning.add(uuid);
        Prize winner = pickPrize();

        Prize[] tape = new Prize[32];
        for (int i = 0; i < 31; i++) {
            tape[i] = prizes[ThreadLocalRandom.current().nextInt(prizes.length)];
        }
        tape[31] = winner;

        new BukkitRunnable() {
            int step = 0;
            int wait = 0;

            @Override
            public void run() {
                if (!p.isOnline()) {
                    spinning.remove(uuid);
                    givePrize(p, winner);
                    cancel();
                    return;
                }

                if (wait > 0) {
                    wait--;
                    return;
                }

                if (step < 31) {
                    Prize current = tape[step];
                    p.sendTitle(
                            color("&#55FFFF❄ &#FFD700&lНОВЫЙ ГОД &#55FFFF❄"),
                            color(current.title()),
                            0, 12, 2
                    );
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.9f, 0.8f + (step / 35.0f));

                    if (step > 25) wait = 4;
                    else if (step > 20) wait = 2;
                    else if (step > 14) wait = 1;

                    step++;
                } else {
                    spinning.remove(uuid);
                    p.sendTitle(
                            color("&#55FF55&l★ С НОВЫМ ГОДОМ! ★"),
                            color("&#FFD700Ваш подарок: " + winner.title()),
                            5, 70, 15
                    );
                    p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.1f);
                    p.getWorld().spawnParticle(Particle.FIREWORK, p.getLocation().add(0, 1.5, 0), 35, 0.5, 0.5, 0.5, 0.15);
                    givePrize(p, winner);
                    cancel();
                }
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void givePrize(Player p, Prize prize) {
        String name = p.getName();
        p.sendMessage("");
        p.sendMessage(color("&#55FFFF╔══════════════════════════════════════╗"));
        p.sendMessage(color("&#FFD700║  &#55FFFF❄ &lНОВОГОДНИЙ ПОДАРОК &#55FFFF❄"));
        p.sendMessage(color("&#FFD700║  &fВы выиграли: " + prize.title()));
        p.sendMessage(color("&#55FFFF╚══════════════════════════════════════╝"));
        p.sendMessage("");

        switch (prize.id()) {
            case "cases" -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "ncase give " + name + " nosmiki 3");
            case "nosmiki" -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "nosmiki дать " + name + " 11111");
            case "money" -> {
                if (econ != null) {
                    econ.depositPlayer(p, 450000.0);
                } else {
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "eco give " + name + " 450000");
                }
            }
            case "magistr" -> {
                int curWeight = getPlayerRankWeight(p);
                int magistrWeight = RANK_WEIGHTS.getOrDefault("magistr", 60);

                if (curWeight >= magistrWeight) {
                    p.sendMessage(color("&#FFAA00[Новый Год] &cПривилегия Магистр не выдана — ваш текущий донат выше или равен ей!"));
                    return;
                }

                String oldRank = "player";
                if (perms != null && perms.getPrimaryGroup(p) != null) {
                    oldRank = perms.getPrimaryGroup(p);
                }

String path = "temp_ranks." + name.toLowerCase(Locale.ROOT);
if (!dataConfig.contains(path + ".old_rank")) {
dataConfig.set(path + ".old_rank", oldRank);
}
dataConfig.set(path + ".expires", System.currentTimeMillis() + SEVEN_DAYS_MILLIS);
saveData();
Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "rp setrank " + name + " Magistr");
p.sendMessage(color("&#55FF55[Новый Год] &fПривилегия &#FF55FFМагистр &fвыдана на &e7 дней&f! По истечении вернётся ранг &e" + oldRank + "&f."));
}
}
}
private void checkExpiredRanks() {
ConfigurationSection sec = dataConfig.getConfigurationSection("temp_ranks");
if (sec == null) return;
long now = System.currentTimeMillis();
boolean changed = false;
for (String playerKey : new HashSet<>(sec.getKeys(false))) {
long expires = sec.getLong(playerKey + ".expires", 0L);
if (expires > 0 && now >= expires) {
String oldRank = sec.getString(playerKey + ".old_rank", "player");
Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "rp setrank " + playerKey + " " + oldRank);
dataConfig.set("temp_ranks." + playerKey, null);
changed = true;
Player online = Bukkit.getPlayerExact(playerKey);
if (online != null) {
online.sendMessage(color("&#FFAA00[Новый Год] &7Срок новогодней привилегии &#FF55FFМагистр &7истёк. Ваш прежний ранг (&f" + oldRank + "&7) восстановлен!"));
}
}
}
if (changed) {
saveData();
}
}
private int getPlayerRankWeight(Player p) {
if (p.isOp()) return 999;
int max = 10;
if (perms != null) {
String primary = perms.getPrimaryGroup(p);
if (primary != null) {
max = Math.max(max, RANK_WEIGHTS.getOrDefault(primary.toLowerCase(Locale.ROOT), 10));
}
for (String g : perms.getPlayerGroups(p)) {
max = Math.max(max, RANK_WEIGHTS.getOrDefault(g.toLowerCase(Locale.ROOT), 10));
}
}
return max;
}
private Prize pickPrize() {
int total = 0;
for (Prize pr : prizes) total += pr.chance();
int roll = ThreadLocalRandom.current().nextInt(total);
int cur = 0;
for (Prize pr : prizes) {
cur += pr.chance();
if (roll < cur) return pr;
}
return prizes[0];
}
private void loadData() {
dataFile = new File(getDataFolder(), "players.yml");
if (!dataFile.exists()) {
dataFile.getParentFile().mkdirs();
try { dataFile.createNewFile(); } catch (IOException ignored) {}
}
dataConfig = YamlConfiguration.loadConfiguration(dataFile);
}
private synchronized void saveData() {
if (dataFile != null) {
try { dataConfig.save(dataFile); } catch (IOException ignored) {}
}
}
private String color(String text) {
Matcher m = HEX.matcher(text);
StringBuffer sb = new StringBuffer();
while (m.find()) {
m.appendReplacement(sb, ChatColor.of("#" + m.group(1)).toString());
}
return ChatColor.translateAlternateColorCodes('&', m.appendTail(sb).toString());
}
}
