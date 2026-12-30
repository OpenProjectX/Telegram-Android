# OpenProjectX Android

One ARM64 package connects to community and enterprise servers. Enter an HTTPS
host and verify the origin. The app discovers the profile at
`/.well-known/openprojectx`, falling back to the older `/v1/config` on HTTP 404.
Enterprise servers offer LDAP or OIDC. Community servers use a username and
administrator-issued access key. This app does not log into Telegram's network.

Open People → Accounts to add a server, switch accounts or view notification
diagnostics. Each account stores its encrypted enrollment in Android Keystore
protected storage. The server controls expiry and can revoke an enrollment.
Build 14 and earlier use a different certificate. A clean install clears local data and requires signing in again. Only use
trusted servers. Server operators can read the content of ordinary chats.

Use New workspace to create a private team. Owners can long press the workspace
to create a channel with the same members. Reply to messages to start threads.
In a community, enter an exact username and long press a result to save a contact.
See the [server guide](https://github.com/OpenProjectX/tg-rs/blob/master/docs/universal.md)
for server roles, capabilities and deployment limits.

## Applications on tg-rs 0.4.0

Open Home or People → Applications on a server advertising bot support. Start a community bot or request access to a managed application. After approval, open the bot chat and send /start. Replies and inline keyboards use Telegram's chat cells. Use Shared files for attachments. Stop bot withdraws access to future messages. Existing chat history remains.

Community members and enterprise application administrators can register bots. Store the token when shown. Replacing a token also clears the webhook. Configure third-party clients with the [Bot API endpoints and scope guide](https://github.com/OpenProjectX/tg-rs/blob/master/docs/0.4.md). The service receives your ID, name, username when available and messages sent to it.

## ARM64 APK

Run **OpenProjectX Android release** under Actions on master. Ordinary runs provide a signed APK and SHA256SUMS in the signed-arm64 artifact for 14 days. Enable **Publish a public GitHub release** when dispatching the workflow to create the release and tag. The signing and publishing jobs do not run Gradle. Keep ANDROID_SIGNING_KEY_BASE64 and ANDROID_SIGNING_PASSWORD in the fork's repository secrets. Back up the PKCS12 keystore, alias openprojectx, and password securely before rotating or replacing credentials. Android updates require the same signing key.

The fork build uses org.openprojectx.messenger. It skips the upstream Google Services plugin because that Firebase project has no registration for this package. Configure your own Google services and Telegram developer credentials before distributing to users. Official Telegram sign-in, push, maps and other provider integrations require separate validation.

To build the unsigned variant locally, initialize submodules, install the SDK versions listed in the workflow and run the following command.

```sh
./gradlew :TMessagesProj_App:assembleAfatRelease -Popenprojectx
```
