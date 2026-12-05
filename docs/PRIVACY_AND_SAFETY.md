# Privacy & safety

EasyEnglish has no accounts, no analytics, no ads and no tracking. This page lists exactly what
leaves the phone.

| Data | Where it goes | Notes |
| :--- | :--- | :--- |
| Your speech (coach) | Android's speech recognition service | Usually Google's on-device or online recognizer, per your phone's settings |
| Coach messages | Google Gemini (own key) **or** the coach server you configured | The last 20 messages are sent as context. Nothing is stored by the app outside the phone's memory. |
| Gemini API key | Encrypted on the phone (Tink AES-256-GCM, Android Keystore) | Sent only to Google, in a header, never in a URL |
| Anonymous install ID | Coach server only | Random UUID used for its daily quota; not linked to you |
| Display name | The person you call, via the signaling server | Optional; defaults to "Learner" |
| Call setup (only if the signaling server is unset or unreachable) | The public ntfy.sh relay | Compressed WebRTC offer/answer and network candidates (they include IP addresses), sent to a topic named by a hash of the room code, with ntfy's "don't cache" option. Topics on ntfy.sh are public: someone who knew your room code could read this setup data, but not your audio. Turn the fallback off in Settings → Advanced. |
| Call audio | Directly to the other phone | WebRTC DTLS-SRTP, end-to-end encrypted. Never touches our servers unless you configure a TURN relay, which still can't decrypt it. |
| IP address | The other phone and the STUN server (normal for P2P calls) | Turn on **Settings → Advanced → Hide my IP address** with a TURN server to avoid this |
| Settings, streak, counts | Stay on the phone | Excluded from cloud backup |

## Verifying a call is private

Both phones show a 4-digit code and four emojis derived from the two DTLS certificate fingerprints.
Read them aloud to each other: if they match, nobody — including the signaling server — is in the
middle.

## Safety in calls

- **Friend rooms** only connect people who share the code.
- **Random partner** connects you with another learner who is searching at the same moment. There
  is no content moderation or reporting service, because the app has no backend that could review
  reports. You can hang up at any time, and nobody can call you back unless you share a room code.
- Rooms hold exactly two people; a third person is turned away.
