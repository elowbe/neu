# Zonos3 node

`Zonos3Node` speaks text with Zyphra's [ZONOS3-Mini](https://www.zyphra.com/our-work/zonos3-mini) on this
computer: 44 languages, 44.1 kHz, up to 10 minutes a run. It returns an `Audio` object.

## How it runs

Zyphra ships the model as an HTTP server, so the node runs that server and speaks its API
([reference](https://github.com/Zyphra/ZONOS3-Mini/blob/main/docs/api.md)). One server is shared by every
Zonos3 node (`Zonos3Server`). On first use `zonos3_setup.py`:

1. downloads the pinned runtime source into `models/zonos3/runtime-<commit>` in Neu's application data;
2. installs it from upstream's lock file with `uv`, which also brings the Python 3.12 the runtime pins
   (`python-command` only has to run the setup script, so any Python 3 with `venv` will do);
3. downloads the weights the run needs from `Zyphra/ZONOS3-Mini` into the Hugging Face cache in model
   storage (`<location>/huggingface`, see `com.loom.ModelStorage`), so they follow the Model Storage setting,
   and Settings lists and unloads the model like any other;
4. becomes the server on a free local port.

| `backend` | Runs on | Status |
| --- | --- | --- |
| `auto` | `mlx` on Apple Silicon, `cuda` on Linux with an NVIDIA GPU | |
| `mlx` | Apple Silicon, the GGUF weights in MLX | tested |
| `cuda` | Linux, NVIDIA GPU, CUDA 12.8 toolkit; upstream's Mini-SGLang server | launch follows upstream's `serve.sh`; not run here |
| `server` | any ZONOS3 server at `server-url` | tested against the MLX server |

Windows, Intel Macs and Linux without an NVIDIA GPU have no local backend; point `server-url` at a server,
such as Zyphra's C++/ggml build or one on another machine.

Weights download in parts, the larger ones only when asked for:

| Part | Size | Needed for |
| --- | --- | --- |
| core | 1.2 GB | speech, the 27 built-in voices, cloning by speaker embedding, steering controls |
| reference | 5.6 GB | `speaker-mode` `reference` with your own clip connected to `voice` |
| full decoder | 2.2 GB | `decoder` `full_mr` |
| edit | 7.2 GB | `edit-audio` (includes the 1.3 GB forced aligner) |

`keep-loaded` leaves the server running between runs; otherwise it stops when its last run ends. A run that
needs a part the running server was started without restarts it. Closing Neu stops it.

## Inputs

| Port | Meaning |
| --- | --- |
| `text` | What to say. May carry the model's markers: ``–`` after a word for a pause of about 0.25, 0.5, 1 or 2 s, and a word's pronunciation as IPA between `` and `` |
| `voice` | A dropdown of the 27 built-in voices (10 English, 2 each of German, Hindi, Italian, Korean, Mandarin, Portuguese, Spanish and Telugu, 1 French). Connect an `Audio` value or a path to a clip (5–60 s), or a saved `.npy`/`.npz` speaker embedding, to clone that voice instead |
| `blend-voice`, `blend` | A second built-in voice, and how far towards it (0–1); `none` turns blending off |
| `speaker-mode` | `embedding` clones from a speaker vector and allows voice-design controls; `reference` clones from the raw clip |
| `speaker-cfg-scale` | Guidance towards the reference; 1 is off |
| `language` | Text-normalization language, e.g. `en_us`, `fr_fr`, `cmn` |
| `controls` | Steering doses as JSON, see below |
| `control-spans` | Controls over part of the text: `[{"text": "these words", "controls": {...}}]`, or `start`/`end` character offsets |
| `temperature`, `top-k`, `top-p`, `seed` | Sampling; seed −1 is random and `seed-used` reports it |
| `max-seconds` | Length limit; 0 leaves it to the model |
| `laci` | Guards against skipped or repeated words |
| `start-immediately` | Speech from the first frame, without the short lead-in silence |
| `decoder` | `keep2_plain` (default, fast) or `full_mr` (full size) |
| `edit-audio`, `edit-original-text` | Speech editing: the recording is re-spoken to say `text`. Without the original transcript the server must have speech recognition set up |
| `play` | Plays the speech as it is generated |
| `options` | Any other `GenerateRequest` field by its API name, applied last: `{"condition_values": {"speaking_rate": 14, "loudness": -20}, "min_p": 0.05, "repetition_penalty": 2}` |
| `output-path` | Where to write; the extension picks the format (`.wav`, `.mp3`, `.ogg`). Empty writes a WAV to `data/zonos3` |

### Controls

`controls` takes the names Zonos Voice Studio uses, read from the running server, so they follow the
steering bundle it serves. A negative dose moves a two-sided control the other way.

| Group | Names (dose range) |
| --- | --- |
| Voice | `gender`, `age`, `pitch`, `range` (−3..3) |
| Texture | `deep`, `bright`, `husky`, `raspy`, `soft`, `authority` (0..6), `room` (−4..6) |
| Delivery | `projection` (−3 whispers .. 4 loud), `pace` (−3..3), `chatty` (−5..5), `hesitant` (−8..20), `lively` (−16..16), `emphasis` (0..6) |
| Mood | `valence`, `arousal` (−6..6), `angry`, `happy` (0..6), `sad`, `calm` (0..8), `scared` (0..14), `confused` (0..4) |
| Accent | `american`, `british`, `scottish`, `irish`, … (0..2) |

A key with a dot is a raw direction and is sent as written, e.g. `{"mood.valence": 3.2}`. The
`control-names` output lists every name with its range, then every raw direction. Voice and accent
controls move the speaker embedding, so they need `speaker-mode` `embedding`.

Example: `{"happy": 3, "pace": -1, "british": 1.5}` with
`[{"text": "between you and me", "controls": {"projection": -2}}]` whispers those four words.

`Zonos3ControlsNode` (Zonos3 Controls) builds this JSON instead: one number input per control (0 leaves it
alone, doses are clamped to the ranges above; Intonation is the server's `range`), an `accent` dropdown with
`accent-strength`, and `base` to merge in other controls. Connect its `controls` output to `controls`. With
`span-text` set, its `control-spans` output applies the same controls to those words, after any spans
connected to its `spans` input, so several of them chain into the Zonos3 node's `control-spans`.

`Zonos3PresetNode` (Zonos3 Preset) picks the controls from a `preset` dropdown of moods (serious, sexy,
flirty, annoyed, angry, happy, sad, scared, calm, bored, sarcastic, menacing, …) and speaking tasks
(narrator, audiobook, news anchor, announcer, customer service, teacher, ASMR, whisper, phone call, …).
`gender` is its own dropdown (as voice, slightly or fully feminine or masculine: `gender` ±1 or ±2).
`strength` scales the preset, not the gender. `base` adds other controls, so presets stack with each other
or with a Zonos3 Controls node; it has the same `span-text` and `spans` as Zonos3 Controls.

## Verification

Run the offline checks from the repository root.

```sh
mvn -Dtest=Zonos3NodeTest,Zonos3ControlsNodeTest,Zonos3PresetNodeTest test
```

To try live speech generation, add `-Dzonos3.url=http://127.0.0.1:1919` for an existing server.
The alternative `-Dzonos3.local=true` installs dependencies and downloads weights.

The live runs generate plain speech, a styled blend of two voices with a control span and LACI written as
MP3, and a cloned voice. `SOURCE`, `SUBMODULES` and `WEIGHTS` in `zonos3_setup.py` pin the runtime commit
and the weight revision together; the servers refuse GGUF files from other releases, so move them together.
