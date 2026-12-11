# Audio licences

Where the voices in the audio pack came from, and what licence each one carries.
Sound effects and the crowd bed are covered in HANDOFF.md.

## Voices made for this project

| Family | Clips | Engine | Voice | Training data |
| --- | --- | --- | --- | --- |
| TV director cues | `dr_*` (13) | Piper (piper-tts) | `en_GB-vctk` medium, speaker p227 | VCTK, CC BY 4.0 |
| Third umpire | `tu_*` (44) | Kokoro-82M | `bm_george` | Kokoro-82M weights, Apache-2.0 |

Both engines run offline on the machine that makes the clips. Neither engine is
part of the app: what ships is the audio files. Piper is GPL-3.0-or-later and
Kokoro-82M is Apache-2.0.

## Attribution

The director's voice comes from a model trained on VCTK, which is CC BY 4.0 and
asks to be credited. The model was also fine-tuned from a Hi-Fi TTS base voice,
which is CC BY 4.0 as well. The credit line:

> The TV director's voice was generated with a speech model trained on the VCTK
> corpus, Centre for Speech Technology Research, University of Edinburgh,
> licensed under CC BY 4.0 (https://datashare.ed.ac.uk/handle/10283/3443), and
> fine-tuned from a Hi-Fi TTS base model, licensed under CC BY 4.0
> (https://www.openslr.org/109/).

Kokoro-82M is Apache-2.0: https://huggingface.co/hexgrad/Kokoro-82M

## Not covered here

The commentary, the field umpire and the auctioneer voices were not made with
these engines, and the crowd bed's provenance is still an open question. Both
are written up in HANDOFF.md, which needs a human to close it out before release.
