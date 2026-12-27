package com.grandland.staffchat;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class GrandLandStaffChatPlugin extends JavaPlugin implements Listener {

    private String staffChannelId;
    private String staffPermission;
    private String discordToMcFormat;
    private String mcToDiscordFormat;

    private String staffLogsChannelId;
    private boolean logCommands;
    private String commandLogPermission;
    private String commandLogFormat;
    private boolean logWorldEditCommands;
    private Set<String> excludedCommands = new HashSet<>();
    private Set<String> loggedCommands = new HashSet<>();

    private Object jdaListenerProxy;
    private boolean jdaHooked = false;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();

        getServer().getPluginManager().registerEvents(this, this);
        registerCmiStaffEvent();

        // DiscordSRV initializes JDA asynchronously; poll briefly until JDA is ready
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (!jdaHooked) {
                tryHookDiscordSrvJda();
            }
        }, 40L, 60L);

        getLogger().info("GrandLandStaffChat v" + getDescription().getVersion()
            + " enabled (staff-chat=" + staffChannelId
            + ", staff-logs=" + (logCommands && !staffLogsChannelId.isEmpty() ? staffLogsChannelId : "disabled") + ").");
    }

    @Override
    public void onDisable() {
        if (jdaHooked && jdaListenerProxy != null) {
            try {
                Object jda = getDiscordSrvJda();
                if (jda != null) {
                    Method remove = jda.getClass().getMethod("removeEventListener", Object[].class);
                    remove.invoke(jda, (Object) new Object[]{ jdaListenerProxy });
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void loadSettings() {
        reloadConfig();
        this.staffChannelId = getConfig().getString("staff-channel-id", "1584703388401147934").trim();
        this.staffPermission = getConfig().getString("staff-permission", "cmi.command.staffmsg").trim();
        this.discordToMcFormat = getConfig().getString("discord-to-mc-format", "&8[&cStaff &9Discord&8] &e%user%&7: &f%message%");
        this.mcToDiscordFormat = getConfig().getString("mc-to-discord-format", "**[MC] %user%:** %message%");

        this.staffLogsChannelId = getConfig().getString("staff-logs-channel-id", "1586856505876029530").trim();
        this.logCommands = getConfig().getBoolean("log-commands", true);
        this.commandLogPermission = getConfig().getString("command-log-permission", "cmi.command.staffmsg").trim();
        this.commandLogFormat = getConfig().getString("command-log-format",
            "🛡️ **[MC] %user%** (`%world%` %x%, %y%, %z%): `%command%`");
        this.logWorldEditCommands = getConfig().getBoolean("log-worldedit-commands", true);

        Set<String> excluded = new HashSet<>();
        List<String> excludedList = getConfig().getStringList("excluded-commands");
        for (String entry : excludedList) {
            String norm = normalizePattern(entry);
            if (!norm.isEmpty()) excluded.add(norm);
        }
        this.excludedCommands = excluded;

        Set<String> logged = new HashSet<>();
        List<String> loggedList = getConfig().getStringList("logged-commands");
        for (String entry : loggedList) {
            String norm = normalizePattern(entry);
            if (!norm.isEmpty()) logged.add(norm);
        }
        this.loggedCommands = logged;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!"staffchat".equalsIgnoreCase(command.getName())) return false;
        if (!sender.hasPermission("grandlandstaffchat.admin")) {
            sender.sendMessage(ChatColor.RED + "You do not have permission to use this command.");
            return true;
        }
        if (args.length == 1 && "reload".equalsIgnoreCase(args[0])) {
            loadSettings();
            sender.sendMessage(ChatColor.GREEN + "GrandLandStaffChat reloaded (log-commands=" + logCommands
                + ", logged-patterns=" + loggedCommands.size()
                + ", excluded-patterns=" + excludedCommands.size() + ").");
            return true;
        }
        sender.sendMessage(ChatColor.YELLOW + "Usage: /" + label + " reload");
        return true;
    }

    // -------------------- MC -> Discord #staff-logs (Staff/Admin Command Audit) --------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        if (!logCommands || staffLogsChannelId.isEmpty()) return;

        Player player = event.getPlayer();
        if (!player.isOp() && !player.hasPermission(commandLogPermission)) return;

        String raw = event.getMessage();
        if (raw == null) return;
        raw = raw.trim();
        if (!raw.startsWith("/") || raw.length() < 2) return;

        String withoutSlash = raw.substring(1).trim();
        if (withoutSlash.isEmpty()) return;
        String[] parts = withoutSlash.split("\\s+");
        String firstToken = parts[0].toLowerCase(Locale.ROOT);

        boolean isDoubleSlash = raw.startsWith("//");
        if (isDoubleSlash) {
            if (!logWorldEditCommands || !isWorldEditCommand(firstToken)) return;
        } else {
            String root = stripNamespace(parts[0]).toLowerCase(Locale.ROOT);
            String rootSub = parts.length >= 2 ? root + " " + parts[1].toLowerCase(Locale.ROOT) : "";

            if (matchesAny(excludedCommands, root, rootSub)) return;
            boolean namespacedWorldEdit = logWorldEditCommands
                && (firstToken.startsWith("worldedit:") || firstToken.startsWith("fastasyncworldedit:"))
                && isWorldEditCommand(firstToken);
            if (!namespacedWorldEdit && !matchesAny(loggedCommands, root, rootSub)) return;
        }

        Location loc = player.getLocation();
        String worldName = loc.getWorld() != null ? loc.getWorld().getName() : "unknown";
        String safeCommand = raw.replace("`", "'");
        String formatted = commandLogFormat
            .replace("%user%", escapeDiscord(player.getName()))
            .replace("%world%", worldName)
            .replace("%x%", String.valueOf(loc.getBlockX()))
            .replace("%y%", String.valueOf(loc.getBlockY()))
            .replace("%z%", String.valueOf(loc.getBlockZ()))
            .replace("%command%", safeCommand);

        sendToDiscordChannel(staffLogsChannelId, formatted, "#staff-logs");
    }

    private boolean isWorldEditCommand(String commandLabel) {
        CommandMap map = Bukkit.getCommandMap();
        if (map == null) return false;
        Command cmd = map.getCommand(commandLabel);
        if (cmd == null) return false;
        if (cmd instanceof PluginIdentifiableCommand pic) {
            String pluginName = pic.getPlugin().getName();
            return "FastAsyncWorldEdit".equalsIgnoreCase(pluginName)
                || "WorldEdit".equalsIgnoreCase(pluginName);
        }
        String className = cmd.getClass().getName().toLowerCase(Locale.ROOT);
        if (className.contains("worldedit") || className.contains("fawe")) {
            return true;
        }
        Map<String, Command> known = map.getKnownCommands();
        return known.containsKey("fastasyncworldedit:" + commandLabel)
            || known.containsKey("worldedit:" + commandLabel);
    }

    private static String normalizePattern(String s) {
        if (s == null) return "";
        String norm = s.trim().toLowerCase(Locale.ROOT);
        while (norm.startsWith("/")) {
            norm = norm.substring(1);
        }
        return norm.replaceAll("\\s+", " ");
    }

    private static String stripNamespace(String token) {
        int idx = token.indexOf(':');
        return idx >= 0 && idx + 1 < token.length() ? token.substring(idx + 1) : token;
    }

    private static boolean matchesAny(Set<String> patterns, String root, String rootSub) {
        if (patterns.contains(root)) return true;
        return !rootSub.isEmpty() && patterns.contains(rootSub);
    }

    // -------------------- MC -> Discord (CMIStaffMessageEvent) --------------------

    @SuppressWarnings("unchecked")
    private void registerCmiStaffEvent() {
        try {
            Class<? extends Event> eventClass = (Class<? extends Event>) Class.forName("com.Zrips.CMI.events.CMIStaffMessageEvent");
            Method getSentBy = eventClass.getMethod("getSentBy");
            Method getMessage = eventClass.getMethod("getMessage");

            EventExecutor executor = (listener, event) -> {
                if (!eventClass.isInstance(event)) return;
                try {
                    CommandSender sender = (CommandSender) getSentBy.invoke(event);
                    String rawMsg = (String) getMessage.invoke(event);
                    if (rawMsg == null || rawMsg.trim().isEmpty()) return;

                    String senderName = sender != null ? sender.getName() : "Console";
                    String strippedHex = rawMsg.replaceAll("\\{#[0-9a-fA-F]{6}\\}", "").replaceAll("&#[0-9a-fA-F]{6}", "");
                    String cleanMsg = ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&', strippedHex)).trim();
                    cleanMsg = stripCmiStaffPrefix(cleanMsg, senderName);
                    if (cleanMsg.isEmpty()) return;

                    String formatted = mcToDiscordFormat
                        .replace("%user%", escapeDiscord(senderName))
                        .replace("%message%", cleanMsg);

                    sendToDiscordChannel(staffChannelId, formatted, "#staff-chat");
                } catch (Exception e) {
                    getLogger().warning("Error forwarding CMI staff chat to Discord: " + e.getMessage());
                }
            };

            getServer().getPluginManager().registerEvent(eventClass, this, EventPriority.MONITOR, executor, this, true);
            getLogger().info("Hooked CMIStaffMessageEvent for MC -> Discord staff chat.");
        } catch (Exception e) {
            getLogger().severe("Could not hook CMIStaffMessageEvent: " + e.getMessage());
        }
    }

    private void sendToDiscordChannel(String channelId, String content, String label) {
        if (channelId == null || channelId.isEmpty()) return;
        try {
            Object jda = getDiscordSrvJda();
            if (jda == null) return;
            Method getChannel = jda.getClass().getMethod("getTextChannelById", String.class);
            Object channel = getChannel.invoke(jda, channelId);
            if (channel == null) {
                getLogger().warning("Discord " + label + " channel not found (ID " + channelId + ") or bot lacks View Channel permission.");
                return;
            }
            Method sendMessage = channel.getClass().getMethod("sendMessage", CharSequence.class);
            Object action = sendMessage.invoke(channel, content);
            action.getClass().getMethod("queue").invoke(action);
        } catch (Exception e) {
            getLogger().warning("Failed sending to Discord " + label + ": " + e.getMessage());
        }
    }

    // -------------------- Discord -> MC (JDA EventListener via Proxy) --------------------

    private void tryHookDiscordSrvJda() {
        try {
            Object jda = getDiscordSrvJda();
            if (jda == null) return;

            Class<?> listenerIface = Class.forName("github.scarsz.discordsrv.dependencies.jda.api.hooks.EventListener");
            Class<?> msgEventClass = Class.forName("github.scarsz.discordsrv.dependencies.jda.api.events.message.guild.GuildMessageReceivedEvent");

            this.jdaListenerProxy = Proxy.newProxyInstance(
                listenerIface.getClassLoader(),
                new Class<?>[]{ listenerIface },
                (proxy, method, args) -> {
                    if ("onEvent".equals(method.getName()) && args != null && args.length == 1 && msgEventClass.isInstance(args[0])) {
                        handleDiscordStaffMessage(args[0]);
                    }
                    return null;
                }
            );

            Method addListener = jda.getClass().getMethod("addEventListener", Object[].class);
            addListener.invoke(jda, (Object) new Object[]{ jdaListenerProxy });
            this.jdaHooked = true;
            getLogger().info("Hooked DiscordSRV JDA for Discord -> MC staff chat.");
        } catch (Exception e) {
            // Try modern JDA MessageReceivedEvent fallback if GuildMessageReceivedEvent isn't present
            tryHookModernJda();
        }
    }

    private void tryHookModernJda() {
        try {
            Object jda = getDiscordSrvJda();
            if (jda == null) return;

            Class<?> listenerIface = Class.forName("github.scarsz.discordsrv.dependencies.jda.api.hooks.EventListener");
            Class<?> msgEventClass = Class.forName("github.scarsz.discordsrv.dependencies.jda.api.events.message.MessageReceivedEvent");

            this.jdaListenerProxy = Proxy.newProxyInstance(
                listenerIface.getClassLoader(),
                new Class<?>[]{ listenerIface },
                (proxy, method, args) -> {
                    if ("onEvent".equals(method.getName()) && args != null && args.length == 1 && msgEventClass.isInstance(args[0])) {
                        handleDiscordStaffMessage(args[0]);
                    }
                    return null;
                }
            );

            Method addListener = jda.getClass().getMethod("addEventListener", Object[].class);
            addListener.invoke(jda, (Object) new Object[]{ jdaListenerProxy });
            this.jdaHooked = true;
            getLogger().info("Hooked DiscordSRV JDA (MessageReceivedEvent) for Discord -> MC staff chat.");
        } catch (Exception ignored) {
        }
    }

    private void handleDiscordStaffMessage(Object event) {
        try {
            Object channel = event.getClass().getMethod("getChannel").invoke(event);
            String channelId = (String) channel.getClass().getMethod("getId").invoke(channel);
            if (!staffChannelId.equals(channelId)) return;

            Object author = event.getClass().getMethod("getAuthor").invoke(event);
            boolean isBot = (Boolean) author.getClass().getMethod("isBot").invoke(author);
            if (isBot) return;

            Object message = event.getClass().getMethod("getMessage").invoke(event);
            boolean isWebhook = (Boolean) message.getClass().getMethod("isWebhookMessage").invoke(message);
            if (isWebhook) return;

            String text = ((String) message.getClass().getMethod("getContentDisplay").invoke(message)).trim();
            if (text.isEmpty()) return;

            String displayName;
            Object member = event.getClass().getMethod("getMember").invoke(event);
            if (member != null) {
                displayName = (String) member.getClass().getMethod("getEffectiveName").invoke(member);
            } else {
                displayName = (String) author.getClass().getMethod("getName").invoke(author);
            }

            String mcLine = ChatColor.translateAlternateColorCodes('&',
                discordToMcFormat.replace("%user%", displayName).replace("%message%", text));

            Bukkit.getScheduler().runTask(this, () -> {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.hasPermission(staffPermission)) {
                        p.sendMessage(mcLine);
                    }
                }
                getLogger().info("[Staff Discord] " + displayName + ": " + text);
            });
        } catch (Exception e) {
            getLogger().warning("Error handling Discord #staff-chat message: " + e.getMessage());
        }
    }

    private Object getDiscordSrvJda() {
        try {
            if (getServer().getPluginManager().getPlugin("DiscordSRV") == null) return null;
            Class<?> dsrvClass = Class.forName("github.scarsz.discordsrv.DiscordSRV");
            Object plugin = dsrvClass.getMethod("getPlugin").invoke(null);
            if (plugin == null) return null;
            return plugin.getClass().getMethod("getJda").invoke(plugin);
        } catch (Exception e) {
            return null;
        }
    }

    private static String stripCmiStaffPrefix(String msg, String senderName) {
        String s = msg.trim();
        // CMIStaffMessageEvent#getMessage() includes CMI's formatted prefix, e.g. "[Staff][[OffDuty-Admin] TimecastLIVE] hello"
        if (s.regionMatches(true, 0, "[Staff]", 0, 7)) {
            s = s.substring(7).trim();
            if (s.startsWith("[")) {
                int depth = 0;
                int closeIdx = -1;
                for (int i = 0; i < s.length(); i++) {
                    char c = s.charAt(i);
                    if (c == '[') depth++;
                    else if (c == ']') {
                        depth--;
                        if (depth == 0) {
                            closeIdx = i;
                            break;
                        }
                    }
                }
                if (closeIdx > 0) {
                    String inside = s.substring(1, closeIdx);
                    if (inside.toLowerCase().contains(senderName.toLowerCase()) || inside.startsWith("[")) {
                        s = s.substring(closeIdx + 1).trim();
                        if (s.startsWith(":")) s = s.substring(1).trim();
                    }
                }
            }
        }
        return s;
    }

    private static String escapeDiscord(String s) {
        return s.replace("_", "\\_").replace("*", "\\*").replace("`", "\\`");
    }
}
