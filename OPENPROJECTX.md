# OpenProjectX Android

Choose **Start Messaging** or **Add Account**. On the phone number screen, enter your number for Telegram or tap **Use a custom server** to sign in with a work account. You can enter a hostname without the https:// prefix. For the OpenProjectX deployment, enter https://tg.openprojectx.org and sign in with your OpenLDAP username and work password. Verify the HTTPS origin before entering credentials. Other servers may still use OIDC device authorization.

Private sign-in uses a free Telegram account slot. Telegram's own main tabs, dialog list and conversation UI handle navigation after login. The private transport sends a limited set of boxed TL methods over HTTPS to /v1/rpc. The supported scope is direct text, Saved Messages and directory queries. Unsupported controls remain visible. Media transfers, groups, channels, calls and push are not integrated. Existing builds 3 and 4 use the older standalone workspace.

Tokens are held in memory. Telegram can cache account data locally. After expiry or a process restart, sign in again. Use only a trusted server. The server operator can read private messages.

## ARM64 APK

Run **OpenProjectX Android release** under Actions on master. Ordinary runs provide a signed APK and SHA256SUMS in the signed-arm64 artifact for 14 days. Enable **Publish a public GitHub release** when dispatching the workflow to create the release and tag. The signing and publishing jobs do not run Gradle. Keep ANDROID_SIGNING_KEY_BASE64 and ANDROID_SIGNING_PASSWORD in the fork's repository secrets. Back up the PKCS12 keystore, alias openprojectx, and password securely before rotating or replacing credentials. Android updates require the same signing key.

The fork build uses org.openprojectx.messenger. It skips the upstream Google Services plugin because that Firebase project has no registration for this package. Configure your own Google services and Telegram developer credentials before distributing to users. Official Telegram sign-in, push, maps and other provider integrations require separate validation.

To build the unsigned variant locally, initialize submodules, install the SDK versions listed in the workflow and run the following command.

```sh
./gradlew :TMessagesProj_App:assembleAfatRelease -Popenprojectx
```
