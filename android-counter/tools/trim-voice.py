"""Trim silence, retaining every spoken phoneme and short natural margins."""
from pathlib import Path
import array
import wave

folder=Path(__file__).resolve().parents[1]/'app/src/main/assets/voice'
for path in folder.glob('*.wav'):
    with wave.open(str(path),'rb') as reader:
        params=reader.getparams();samples=array.array('h',reader.readframes(reader.getnframes()))
    assert params.nchannels==1 and params.sampwidth==2
    active=[i for i,v in enumerate(samples) if abs(v)>80]
    assert active, path
    first=max(0,active[0]-int(.04*params.framerate));last=min(len(samples),active[-1]+int(.07*params.framerate))
    with wave.open(str(path),'wb') as writer:
        writer.setparams(params);writer.writeframes(samples[first:last].tobytes())
print('Trimmed and verified',len(list(folder.glob('*.wav'))),'Mandarin clips.')
