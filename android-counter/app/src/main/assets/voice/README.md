# Offline Mandarin voice clips

Created locally with Windows Microsoft Huihui Desktop, for this personal family app. Only rendered PCM WAV files are packaged; the speech engine is not redistributed. App playback uses no TTS service or network request.

Regenerate using `tools/generate-voice.ps1` on a Windows machine with that voice installed, then run `tools/trim-voice.py` to remove leading and trailing silence. `tools/assemble-countdown.py` combines the countdown words into clips with one-second beats. The app uses media volume for all speech.
