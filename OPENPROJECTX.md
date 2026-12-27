# OpenProjectX Android

Use **Start Messaging** for Telegram or **Custom server** for the separate private workspace. For the OpenProjectX deployment, enter https://tg.openprojectx.org and sign in with your OpenLDAP username and work password. Verify the HTTPS origin before entering credentials. Other servers may still use OIDC device authorization.

After sign-in, **Chats** shows conversations with recent previews and unread counts. Tap the pencil or **Contacts** to start a conversation. A colleague appears after signing in for the first time. Back returns to Chats and backgrounds the app from Chats. Use **Settings → Sign out** to return to Telegram. The app remembers only the server address across process restarts. The private session expires according to server policy. Private chats use the workspace API and foreground polling, with no Telegram cloud sync or push notifications.

## ARM64 APK

Run **OpenProjectX Android release** under Actions on master. Ordinary runs provide a signed APK and SHA256SUMS in the signed-arm64 artifact for 14 days. Enable **Publish a public GitHub release** when dispatching the workflow to create the release and tag. The signing and publishing jobs do not run Gradle. Keep ANDROID_SIGNING_KEY_BASE64 and ANDROID_SIGNING_PASSWORD in the fork's repository secrets. Back up the PKCS12 keystore, alias openprojectx, and password securely before rotating or replacing credentials. Android updates require the same signing key.

The fork build uses org.openprojectx.messenger. It skips the upstream Google Services plugin because that Firebase project has no registration for this package. Configure your own Google services and Telegram developer credentials before distributing to users. Official Telegram sign-in, push, maps and other provider integrations require separate validation.

To build the unsigned variant locally, initialize submodules, install the SDK versions listed in the workflow and run the following command.

```sh
./gradlew :TMessagesProj_App:assembleAfatRelease -Popenprojectx
```
