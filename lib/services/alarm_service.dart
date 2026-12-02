import 'dart:async';
import 'package:audioplayers/audioplayers.dart';

class AlarmService {
  final AudioPlayer _player = AudioPlayer();
  Timer? _loopTimer;
  bool _isActive = false;

  bool get isActive => _isActive;

  Future<void> start() async {
    if (_isActive) return;
    _isActive = true;

    await _playBeep();
    _loopTimer = Timer.periodic(
      const Duration(milliseconds: 550),
      (_) async {
        if (_isActive) {
          await _playBeep();
        }
      },
    );
  }

  Future<void> _playBeep() async {
    try {
      await _player.stop();
      await _player.play(AssetSource('audio/beep.wav'));
    } catch (_) {
      // Abaikan error audio agar tidak mengganggu loop kamera.
    }
  }

  Future<void> stop() async {
    if (!_isActive) return;
    _isActive = false;
    _loopTimer?.cancel();
    _loopTimer = null;
    try {
      await _player.stop();
    } catch (_) {}
  }

  Future<void> dispose() async {
    await stop();
    await _player.dispose();
  }
}
