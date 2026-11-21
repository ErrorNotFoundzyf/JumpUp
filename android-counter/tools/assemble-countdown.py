"""Build single-clip count-ins with speech onsets exactly one second apart.

Uses the existing offline Mandarin clips; no synthesis or network required.
Run again after regenerating the individual voice assets.
"""
from pathlib import Path
import array
import wave

FOLDER = Path(__file__).resolve().parents[1] / "app/src/main/assets/voice"
RATE = 16000
LEAD = int(0.04 * RATE)


def read_clip(name):
    with wave.open(str(FOLDER / f"{name}.wav"), "rb") as reader:
        assert (reader.getnchannels(), reader.getsampwidth(), reader.getframerate()) == (1, 2, RATE)
        samples = array.array("h", reader.readframes(reader.getnframes()))
    active = [i for i, value in enumerate(samples) if abs(value) > 80]
    assert active, name
    # Keep 40 ms before the same activity threshold in every utterance.
    prefix = samples[max(0, active[0] - LEAD):active[0]]
    result = array.array("h", [0]) * (LEAD - len(prefix))
    result.extend(prefix)
    result.extend(samples[active[0]:min(len(samples), active[-1] + int(.07 * RATE))])
    assert len(result) < RATE, (name, "would overlap the next beat")
    return result


for seconds in (1, 2, 3):
    clips = [read_clip(f"n{n}") for n in range(seconds, 0, -1)] + [read_clip("start")]
    output = array.array("h", [0]) * (seconds * RATE + len(clips[-1]))
    for beat, clip in enumerate(clips):
        offset = beat * RATE
        output[offset:offset + len(clip)] = clip
    with wave.open(str(FOLDER / f"countin{seconds}.wav"), "wb") as writer:
        writer.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
        writer.writeframes(output.tobytes())
    # Verify actual PCM onsets, rather than only intended scheduled timestamps.
    onsets = [next(i for i in range(beat * RATE, (beat + 1) * RATE)
                   if i < len(output) and abs(output[i]) > 80) for beat in range(seconds + 1)]
    assert onsets == [LEAD + beat * RATE for beat in range(seconds + 1)], onsets
    print(f"countin{seconds}: onsets {[round(i / RATE, 3) for i in onsets]} s")
