import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../models/distance_config.dart';
import '../widgets/calibration_sheet.dart';
import '../widgets/face_mesh_painter.dart';

class HomeScreen extends StatefulWidget {
  const HomeScreen({super.key});

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> {
  static const MethodChannel _methodChannel = MethodChannel(
    'com.example.face_distance_warning/service',
  );
  static const EventChannel _eventChannel = EventChannel(
    'com.example.face_distance_warning/events',
  );

  StreamSubscription<dynamic>? _eventSubscription;
  int? _textureId;

  DistanceConfig _config = const DistanceConfig();
  DistanceStatus _status = DistanceStatus.stopped;

  bool _isRunning = false;
  double _distanceCm = 0.0;
  double _durationSec = 0.0;
  double? _lastFaceWidthPixels;
  FaceOverlayData? _overlayData;

  @override
  void initState() {
    super.initState();
    _initNativeBridge();
  }

  @override
  void dispose() {
    _eventSubscription?.cancel();
    super.dispose();
  }

  Future<void> _initNativeBridge() async {
    try {
      final textureId = await _methodChannel.invokeMethod<int>('initPreview');
      final initialState = await _methodChannel.invokeMethod<dynamic>('getState');
      if (!mounted) return;
      setState(() {
        _textureId = textureId;
      });
      if (initialState is Map) {
        _applyServiceState(initialState);
      }
      _eventSubscription = _eventChannel.receiveBroadcastStream().listen(
        (event) {
          if (event is Map && mounted) {
            _applyServiceState(event);
          }
        },
        onError: (_) {},
      );
    } catch (_) {
      if (mounted) {
        setState(() => _status = DistanceStatus.cameraError);
      }
    }
  }

  void _applyServiceState(Map<dynamic, dynamic> state) {
    final isRunning = state['isRunning'] == true;
    final statusName = state['status'] as String? ?? 'stopped';
    final distanceCm = (state['distanceCm'] as num?)?.toDouble() ?? 0.0;
    final durationSec = (state['durationSec'] as num?)?.toDouble() ?? 0.0;
    final faceWidthPixels = (state['faceWidthPixels'] as num?)?.toDouble();

    FaceOverlayData? overlay;
    final rawOverlay = state['overlay'];
    if (rawOverlay is Map) {
      final lx = (rawOverlay['leftX'] as num?)?.toDouble();
      final ly = (rawOverlay['leftY'] as num?)?.toDouble();
      final rx = (rawOverlay['rightX'] as num?)?.toDouble();
      final ry = (rawOverlay['rightY'] as num?)?.toDouble();
      final iw = (rawOverlay['imageWidth'] as num?)?.toDouble();
      final ih = (rawOverlay['imageHeight'] as num?)?.toDouble();
      final rotation = (rawOverlay['rotation'] as num?)?.toInt() ?? 0;
      final isFront = rawOverlay['isFrontCamera'] as bool? ?? true;

      if (lx != null &&
          ly != null &&
          rx != null &&
          ry != null &&
          iw != null &&
          ih != null) {
        overlay = FaceOverlayData(
          leftPoint: Offset(lx, ly),
          rightPoint: Offset(rx, ry),
          imageSize: Size(iw, ih),
          rotationDegrees: rotation,
          isFrontCamera: isFront,
        );
      }
    }

    setState(() {
      _isRunning = isRunning;
      _status = _parseStatus(statusName);
      _distanceCm = distanceCm;
      _durationSec = durationSec;
      _lastFaceWidthPixels = faceWidthPixels;
      _overlayData = overlay;
    });
  }

  DistanceStatus _parseStatus(String name) {
    switch (name) {
      case 'starting':
        return DistanceStatus.starting;
      case 'noFace':
        return DistanceStatus.noFace;
      case 'safe':
        return DistanceStatus.safe;
      case 'tooClose':
        return DistanceStatus.tooClose;
      case 'warning':
        return DistanceStatus.warning;
      case 'cameraError':
        return DistanceStatus.cameraError;
      case 'stopped':
      default:
        return DistanceStatus.stopped;
    }
  }

  Map<String, dynamic> _configToMap(DistanceConfig config) {
    return {
      'safeDistance': config.safeDistance,
      'warningDuration': config.warningDuration,
      'knownFaceWidth': config.knownFaceWidth,
      'focalLength': config.focalLength,
    };
  }

  Future<void> _startSystem() async {
    if (_isRunning) return;

    try {
      final canWrite =
          await _methodChannel.invokeMethod<bool>('canWriteSettings') ?? true;
      if (!canWrite && mounted) {
        final action = await showDialog<String>(
          context: context,
          builder: (ctx) => AlertDialog(
            title: const Text('Izin Pengaturan Layar'),
            content: const Text(
              'Aktifkan izin "Ubah Pengaturan Sistem" agar kecerahan layar HP '
              'otomatis meredup saat wajah terlalu dekat.',
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(ctx, 'skip'),
                child: const Text('Nanti Saja'),
              ),
              ElevatedButton(
                onPressed: () => Navigator.pop(ctx, 'open'),
                child: const Text('Buka Pengaturan'),
              ),
            ],
          ),
        );
        if (action == 'open') {
          await _methodChannel.invokeMethod('openWriteSettings');
          return;
        }
      }
    } catch (_) {}

    if (!mounted) return;
    setState(() {
      _status = DistanceStatus.starting;
    });

    try {
      final started = await _methodChannel.invokeMethod<bool>(
        'startService',
        _configToMap(_config),
      );
      if (started != true && mounted) {
        setState(() {
          _isRunning = false;
          _status = DistanceStatus.cameraError;
        });
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text('Izin kamera diperlukan untuk menjalankan monitoring.'),
          ),
        );
      }
    } catch (_) {
      if (mounted) {
        setState(() {
          _isRunning = false;
          _status = DistanceStatus.cameraError;
        });
      }
    }
  }

  Future<void> _stopSystem() async {
    try {
      await _methodChannel.invokeMethod('stopService');
    } catch (_) {}
  }

  Future<void> _switchCamera() async {
    try {
      await _methodChannel.invokeMethod('switchCamera');
    } catch (_) {}
  }

  void _openCalibrationSheet() {
    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(20)),
      ),
      builder: (_) => CalibrationSheet(
        initialConfig: _config,
        currentFaceWidthPixels: _lastFaceWidthPixels,
        onChanged: (updated) {
          setState(() => _config = updated);
          _methodChannel.invokeMethod('updateConfig', _configToMap(updated));
        },
      ),
    );
  }

  String get _statusText {
    switch (_status) {
      case DistanceStatus.stopped:
        return 'BERHENTI';
      case DistanceStatus.starting:
        return 'MEMULAI...';
      case DistanceStatus.noFace:
        return 'TIDAK ADA WAJAH';
      case DistanceStatus.safe:
        return 'AMAN';
      case DistanceStatus.tooClose:
        return 'TERLALU DEKAT';
      case DistanceStatus.warning:
        return 'PERINGATAN';
      case DistanceStatus.cameraError:
        return 'KAMERA ERROR';
    }
  }

  Color get _statusColor {
    switch (_status) {
      case DistanceStatus.safe:
        return const Color(0xFF16A34A);
      case DistanceStatus.tooClose:
        return const Color(0xFFF59E0B);
      case DistanceStatus.warning:
      case DistanceStatus.cameraError:
        return const Color(0xFFDC2626);
      case DistanceStatus.starting:
        return const Color(0xFF2563EB);
      case DistanceStatus.stopped:
      case DistanceStatus.noFace:
        return const Color(0xFF64748B);
    }
  }

  String get _warningMessage {
    switch (_status) {
      case DistanceStatus.safe:
        return '✓ Jarak wajah aman';
      case DistanceStatus.tooClose:
        return '⚠ Wajah terlalu dekat';
      case DistanceStatus.warning:
        return '⚠ PERINGATAN! JAUHKAN WAJAH!';
      case DistanceStatus.noFace:
        return 'Wajah tidak terdeteksi';
      case DistanceStatus.starting:
        return 'Mengaktifkan kamera...';
      case DistanceStatus.cameraError:
        return 'Gagal mengakses kamera';
      case DistanceStatus.stopped:
        return 'Sistem siap digunakan';
    }
  }

  @override
  Widget build(BuildContext context) {
    final showPreview = _isRunning && _textureId != null;

    return Scaffold(
      backgroundColor: const Color(0xFFF1F5F9),
      appBar: AppBar(
        backgroundColor: const Color(0xFF0F172A),
        foregroundColor: Colors.white,
        title: const Text(
          'Face Distance Warning',
          style: TextStyle(fontWeight: FontWeight.bold, fontSize: 18),
        ),
        actions: [
          IconButton(
            onPressed: _switchCamera,
            tooltip: 'Ganti Kamera',
            icon: const Icon(Icons.cameraswitch_rounded),
          ),
          IconButton(
            onPressed: _openCalibrationSheet,
            tooltip: 'Kalibrasi & Pengaturan',
            icon: const Icon(Icons.tune_rounded),
          ),
        ],
      ),
      body: SafeArea(
        child: Column(
          children: [
            Expanded(
              flex: 5,
              child: Container(
                margin: const EdgeInsets.fromLTRB(16, 16, 16, 8),
                decoration: BoxDecoration(
                  color: Colors.black,
                  borderRadius: BorderRadius.circular(16),
                ),
                clipBehavior: Clip.antiAlias,
                child: showPreview
                    ? Stack(
                        fit: StackFit.expand,
                        children: [
                          Texture(textureId: _textureId!),
                          CustomPaint(
                            painter: FaceMeshPainter(overlay: _overlayData),
                          ),
                          Positioned(
                            top: 12,
                            left: 12,
                            child: Container(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 10,
                                vertical: 6,
                              ),
                              decoration: BoxDecoration(
                                color: Colors.black54,
                                borderRadius: BorderRadius.circular(8),
                              ),
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    'Distance: ${_distanceCm.toStringAsFixed(1)} cm',
                                    style: const TextStyle(
                                      color: Colors.white,
                                      fontWeight: FontWeight.bold,
                                      fontSize: 13,
                                    ),
                                  ),
                                  Text(
                                    'Status: $_statusText',
                                    style: TextStyle(
                                      color: _status == DistanceStatus.safe
                                          ? const Color(0xFF4ADE80)
                                          : _statusColor,
                                      fontWeight: FontWeight.bold,
                                      fontSize: 13,
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          ),
                        ],
                      )
                    : Center(
                        child: Column(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Icon(
                              Icons.videocam_off_rounded,
                              size: 48,
                              color: Colors.grey.shade500,
                            ),
                            const SizedBox(height: 8),
                            Text(
                              _status == DistanceStatus.starting
                                  ? 'Menyiapkan kamera...'
                                  : 'Kamera belum aktif',
                              style: TextStyle(color: Colors.grey.shade400),
                            ),
                          ],
                        ),
                      ),
              ),
            ),
            Expanded(
              flex: 4,
              child: Container(
                width: double.infinity,
                margin: const EdgeInsets.fromLTRB(16, 8, 16, 16),
                padding: const EdgeInsets.all(16),
                decoration: BoxDecoration(
                  color: Colors.white,
                  borderRadius: BorderRadius.circular(16),
                ),
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    Row(
                      children: [
                        Expanded(
                          child: _MetricTile(
                            label: 'Jarak Wajah',
                            value: '${_distanceCm.toStringAsFixed(1)} cm',
                          ),
                        ),
                        const SizedBox(width: 12),
                        Expanded(
                          child: _MetricTile(
                            label: 'Durasi Dekat',
                            value: '${_durationSec.toStringAsFixed(1)} dtk',
                          ),
                        ),
                      ],
                    ),
                    Column(
                      children: [
                        Text(
                          _statusText,
                          style: TextStyle(
                            fontSize: 20,
                            fontWeight: FontWeight.bold,
                            color: _statusColor,
                          ),
                        ),
                        const SizedBox(height: 4),
                        Text(
                          _warningMessage,
                          textAlign: TextAlign.center,
                          style: TextStyle(
                            fontSize: 13,
                            fontWeight: FontWeight.w600,
                            color: _statusColor,
                          ),
                        ),
                        const SizedBox(height: 6),
                        Text(
                          'Batas aman: ${_config.safeDistance.toStringAsFixed(0)} cm  •  '
                          'Peringatan: ${_config.warningDuration.toStringAsFixed(1)} dtk',
                          style: const TextStyle(
                            fontSize: 11,
                            color: Color(0xFF64748B),
                          ),
                        ),
                        const SizedBox(height: 2),
                        const Text(
                          'Tetap berjalan di belakang layar saat aktif',
                          style: TextStyle(
                            fontSize: 11,
                            color: Color(0xFF94A3B8),
                          ),
                        ),
                      ],
                    ),
                    Row(
                      children: [
                        Expanded(
                          child: ElevatedButton.icon(
                            onPressed: _isRunning ? null : _startSystem,
                            icon: const Icon(Icons.play_arrow_rounded),
                            label: const Text('MULAI'),
                            style: ElevatedButton.styleFrom(
                              backgroundColor: const Color(0xFF16A34A),
                              foregroundColor: Colors.white,
                              padding: const EdgeInsets.symmetric(vertical: 14),
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(10),
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(width: 12),
                        Expanded(
                          child: ElevatedButton.icon(
                            onPressed: _isRunning ? _stopSystem : null,
                            icon: const Icon(Icons.stop_rounded),
                            label: const Text('STOP'),
                            style: ElevatedButton.styleFrom(
                              backgroundColor: const Color(0xFFDC2626),
                              foregroundColor: Colors.white,
                              padding: const EdgeInsets.symmetric(vertical: 14),
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(10),
                              ),
                            ),
                          ),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _MetricTile extends StatelessWidget {
  final String label;
  final String value;

  const _MetricTile({
    required this.label,
    required this.value,
  });

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(vertical: 10, horizontal: 12),
      decoration: BoxDecoration(
        color: const Color(0xFFF8FAFC),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: const Color(0xFFE2E8F0)),
      ),
      child: Column(
        children: [
          Text(
            label,
            style: const TextStyle(fontSize: 12, color: Color(0xFF64748B)),
          ),
          const SizedBox(height: 4),
          Text(
            value,
            style: const TextStyle(
              fontSize: 20,
              fontWeight: FontWeight.bold,
              color: Color(0xFF0F172A),
            ),
          ),
        ],
      ),
    );
  }
}
