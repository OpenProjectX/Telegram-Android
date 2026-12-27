# OpenProjectX Android

This build connects only to an enterprise server. Enter an approved hostname such as tg.openprojectx.org at launch. Verify the HTTPS origin, then use your work LDAP credentials or approve your organization's OIDC device code. No phone number or personal Telegram account is used.

Open People to browse departments, search employees or create a group. Tap a name to chat and long-press to see profile details. Use the paperclip to send or save private files and images. See the [server protocol and feature limits](https://github.com/OpenProjectX/tg-rs/blob/master/docs/workspace.md). Messages use MTProto 2.0 over HTTPS with the work.request extension. Enrollment, update hints and file transfer use separate TLS endpoints.

Tokens are held in memory. Telegram can cache account data locally. After expiry or a process restart, sign in again. Use only a trusted server. The server operator can read private messages.

## ARM64 APK

Run **OpenProjectX Android release** under Actions on master. Ordinary runs provide a signed APK and SHA256SUMS in the signed-arm64 artifact for 14 days. Enable **Publish a public GitHub release** when dispatching the workflow to create the release and tag. The signing and publishing jobs do not run Gradle. Keep ANDROID_SIGNING_KEY_BASE64 and ANDROID_SIGNING_PASSWORD in the fork's repository secrets. Back up the PKCS12 keystore, alias openprojectx, and password securely before rotating or replacing credentials. Android updates require the same signing key.

The fork build uses org.openprojectx.messenger. It skips the upstream Google Services plugin because that Firebase project has no registration for this package. Configure your own Google services and Telegram developer credentials before distributing to users. Official Telegram sign-in, push, maps and other provider integrations require separate validation.

To build the unsigned variant locally, initialize submodules, install the SDK versions listed in the workflow and run the following command.

```sh
./gradlew :TMessagesProj_App:assembleAfatRelease -Popenprojectx
```
