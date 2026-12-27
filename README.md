# GrandLandStaffChat (`v1.1.1`)

Lightweight two-way bridge (pure Java 17 / Paper API, zero NMS, zero compile-time plugin dependencies) connecting **CMI Staff Chat** (`/sc`, `/staffmsg`) with Discord's `#staff-chat` channel and logging in-game staff/admin commands to Discord's private admin-only `#staff-logs` channel via **DiscordSRV**.

## How It Works
- **MC → Discord (`#staff-chat`):** Listens to CMI's `CMIStaffMessageEvent` via reflection and posts `**[MC] <player>:** <message>` to the configured Discord `#staff-chat` channel.
- **Discord → MC (`#staff-chat`):** Hooks DiscordSRV's JDA `EventListener` via dynamic proxy, ignores bots/webhooks, and delivers `[Staff Discord] <user>: <message>` strictly to online staff with `cmi.command.staffmsg`.
- **Command Audit Logging (`#staff-logs`):** Monitors `PlayerCommandPreprocessEvent` for staff/admins (`cmi.command.staffmsg` or OP) and posts matching moderation, duty, verified WorldEdit/FAWE (`//`), world, and plugin admin commands (with world & coordinates) to `#staff-logs`. Private chats (`/sc`, `/msg`, `/r`, etc.) and double-slash typos like `//flea` are excluded.

## Commands
- `/staffchat reload` (`grandlandstaffchat.admin`) — Reloads `config.yml` live.

## Build
```bash
node build.mjs
```
Produces `dist/GrandLandStaffChat-1.1.1.jar`.
