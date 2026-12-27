# GrandLandStaffChat (`v1.0.1`)

Lightweight two-way bridge (pure Java 17 / Paper API, zero NMS, zero compile-time plugin dependencies) connecting **CMI Staff Chat** (`/sc`, `/staffmsg`) with Discord's `#staff-chat` channel via **DiscordSRV**.

## How It Works
- **MC → Discord:** Listens to CMI's `CMIStaffMessageEvent` via reflection and posts `**[MC Staff] <player>:** <message>` to the configured Discord `#staff-chat` channel.
- **Discord → MC:** Hooks DiscordSRV's JDA `EventListener` via dynamic proxy, ignores bots/webhooks, and delivers `[Staff Discord] <user>: <message>` strictly to online staff with `cmi.command.staffmsg`.

## Build
```bash
node build.mjs
```
Produces `dist/GrandLandStaffChat-1.0.1.jar`.
