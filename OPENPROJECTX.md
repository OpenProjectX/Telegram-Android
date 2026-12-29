# OPX Community comparison

This independent branch starts at TelegramMessenger/Telegram-Android 4a0740dc2 (13.4.6). It ports the OpenProjectX device, encrypted transport, messaging and contact integrations from build 17. It connects only to https://community.openprojectx.org and opens email registration directly when available. An invitation key is another option. It cannot log in to Telegram or the enterprise deployment.

The signed ARM64 package is org.openprojectx.community. It installs alongside org.openprojectx.messenger and keeps its own data. Do not enter official Telegram credentials. The server operator can read ordinary chats. The supported protocol is a subset of Telegram.

Dispatch apk-release.yml against community with publish enabled to release a signed comparison APK. The default release remains the universal client.
