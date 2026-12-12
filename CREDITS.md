# Credits (patch 137, rewritten in patch 308)

Home > Credits, after Settings and before About; also reachable from the first-run welcome ("View credits"). `ui/home/CreditsScreen.kt`.

Patch 308 rewrote the page because patch 137's version had stopped being true. It said the English commentary, the umpires, the toss presenter and the appeal sounds were ElevenLabs. All of those were replaced between patches 242 and 294. A credit page that names the wrong engine is worse than none, because it is the page the licence position rests on.

Sections, in reading order:

1. **How this game is shared**: free, no ads, no purchases, no subscriptions, no donations, non-commercial, source public. Stated here because whether a use is commercial is what most of the audio licences turn on.
2. **Developed by**: Technical Accessibility World, with a link to their YouTube channel.
3. **Hindi commentary**: original, recorded professionally by IAS Production Studios, all copyright reserved by them, with their YouTube channel.
4. **The English voices**: every one is computer generated; none is a recording of a real commentator, umpire or player, and no broadcaster's audio is used.
5. **Gemini**: the commentary box (Algenib the excited lead, Alnilam the calm co-commentator), the field umpire (Orus), the toss presenter (Fenrir), the two captains (Schedar, Algenib), the press conference (Achird, Kore, Rasalgethi, Zephyr, with Schedar as the player), and the six appeals (five Gemini voices layered).
6. **Kokoro-82M** (Apache-2.0): the third umpire, `bm_george`, with a link to the model page.
7. **Piper with the VCTK corpus**: the TV director. The CC BY 4.0 attribution line from `AUDIO_LICENCES.md` is carried in the page (VCTK, and the Hi-Fi TTS base model), with both source links.
8. **ElevenLabs**: the auctioneer's calls and most of the sound effects, including the DRS sounds, the crowd cheers, the rain, the stadium horns and drums, the duck, the run steps and the press conference room. Named so that it is always credited.
9. **Delta Productions**: some sound effects, such as the stumps going down; Play Store and website links.
10. **The auction gavel**: "Gavel on wooden desk" by Aerny, Freesound, CC0, with a link.
11. **Crowd and national anthems**: the long crowd sound under a match is a recording by Arunangshu Banerjee; the anthems are public-domain recordings from Wikimedia Commons. The crowd bed's licence is still open (`HANDOFF.md` section 5); the recordist is credited here either way.
12. **Built with**: Kotlin, AndroidX Core, Lifecycle and Activity Compose, Compose UI, Material 3, Kotlin coroutines and Gson, all Apache-2.0.
13. **Special game supporters**: the sentence says 21 beta testers and thanks them together (he asked for 21; the page said 17). He asked for the number and not a list, so no individual tester is named. `BETA_TESTER_COUNT` in `CreditsScreen.kt` is the one place the number lives.

Accessibility: Back first in the reading order, the page title and every section title are real headings, one paragraph per credit, each link is a full-width button whose content description says it opens outside the game, a link that cannot open is announced in a live region, there are no images and nothing that only makes sense visually, the column order is the reading order, and the page registers its own TalkBack action (Back).

Links are opened with `LocalUriHandler`. The YouTube links are the channels' plain addresses (the "?si=" share-tracking part is left off).
