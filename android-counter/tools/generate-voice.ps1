$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Speech
$jumpAudioDir = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../app/src/main/assets/voice'))
[System.IO.Directory]::CreateDirectory($jumpAudioDir) | Out-Null
$jumpSpeaker = New-Object System.Speech.Synthesis.SpeechSynthesizer
$jumpSpeaker.SelectVoice('Microsoft Huihui Desktop')
$jumpSpeaker.Rate = 1
$jumpFormat = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo(16000, [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen, [System.Speech.AudioFormat.AudioChannel]::Mono)
$jumpPhrases = [ordered]@{
    position='请站到跳绳位置，保持全身入镜。'; start='开始！'; ten='还有十秒';
    time_end='时间到，训练结束。'; complete='训练完成。'; rest='本组完成，休息';
    next='下一组开始'; pause='训练已暂停'; system_pause='训练已暂停，请查看屏幕提示';
    rest_resume='继续休息'; rest_extend='休息延长三十秒'; unclear='识别不清，请调整站位';
    camera_error='摄像头不可用，训练已暂停'; total='本次共完成'; reported='已完成';
    times='次'; seconds='秒'; zero='零'; wan='万'
}
try {
    foreach ($jumpPair in $jumpPhrases.GetEnumerator()) {
        $jumpSpeaker.SetOutputToWaveFile((Join-Path $jumpAudioDir ($jumpPair.Key + '.wav')), $jumpFormat)
        $jumpSpeaker.Speak($jumpPair.Value); $jumpSpeaker.SetOutputToNull()
    }
    $jumpNumbers = @(0..99) + @(100,200,300,400,500,600,700,800,900,1000,2000,3000,4000,5000,6000,7000,8000,9000,10000)
    foreach ($jumpNumber in $jumpNumbers) {
        $jumpSpeaker.SetOutputToWaveFile((Join-Path $jumpAudioDir ('n' + $jumpNumber + '.wav')), $jumpFormat)
        $jumpSpeaker.Speak([string]$jumpNumber); $jumpSpeaker.SetOutputToNull()
    }
} finally { $jumpSpeaker.Dispose() }
Write-Output ('Generated ' + ($jumpNumbers.Count + $jumpPhrases.Count) + ' bundled Mandarin clips.')
