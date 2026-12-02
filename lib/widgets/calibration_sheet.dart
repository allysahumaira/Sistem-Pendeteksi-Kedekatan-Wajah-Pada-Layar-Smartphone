import 'package:flutter/material.dart';
import '../models/distance_config.dart';
import '../services/distance_calculator.dart';

class CalibrationSheet extends StatefulWidget {
  final DistanceConfig initialConfig;
  final double? currentFaceWidthPixels;
  final ValueChanged<DistanceConfig> onChanged;

  const CalibrationSheet({
    super.key,
    required this.initialConfig,
    required this.currentFaceWidthPixels,
    required this.onChanged,
  });

  @override
  State<CalibrationSheet> createState() => _CalibrationSheetState();
}

class _CalibrationSheetState extends State<CalibrationSheet> {
  late DistanceConfig _config;
  late TextEditingController _actualDistanceController;

  @override
  void initState() {
    super.initState();
    _config = widget.initialConfig;
    _actualDistanceController = TextEditingController(
      text: _config.safeDistance.toStringAsFixed(0),
    );
  }

  @override
  void dispose() {
    _actualDistanceController.dispose();
    super.dispose();
  }

  void _update(DistanceConfig next) {
    setState(() => _config = next);
    widget.onChanged(next);
  }

  void _calibrateFocalLength() {
    final faceWidth = widget.currentFaceWidthPixels;
    if (faceWidth == null || faceWidth <= 0) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text('Jalankan sistem dan pastikan wajah terdeteksi dulu.'),
        ),
      );
      return;
    }

    final actualDist = double.tryParse(_actualDistanceController.text.trim());
    if (actualDist == null || actualDist <= 5 || actualDist > 300) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text('Masukkan jarak aktual yang valid (6 - 300 cm).'),
        ),
      );
      return;
    }

    final calibratedFocal = DistanceCalculator.calibrateFocalLength(
      actualDistanceCm: actualDist,
      faceWidthPixels: faceWidth,
      knownFaceWidth: _config.knownFaceWidth,
    );

    _update(_config.copyWith(focalLength: calibratedFocal));
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          'Focal length dikalibrasi menjadi ${calibratedFocal.toStringAsFixed(1)}',
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return SafeArea(
      child: Padding(
        padding: EdgeInsets.only(
          left: 20,
          right: 20,
          top: 16,
          bottom: MediaQuery.of(context).viewInsets.bottom + 20,
        ),
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  const Text(
                    'Kalibrasi & Pengaturan',
                    style: TextStyle(
                      fontSize: 18,
                      fontWeight: FontWeight.bold,
                      color: Color(0xFF0F172A),
                    ),
                  ),
                  TextButton(
                    onPressed: () => _update(const DistanceConfig()),
                    child: const Text('Reset Default'),
                  ),
                ],
              ),
              const Divider(),
              const SizedBox(height: 8),
              _buildSliderTile(
                label: 'Batas Aman',
                valueText: '${_config.safeDistance.toStringAsFixed(0)} cm',
                value: _config.safeDistance,
                min: 20,
                max: 100,
                divisions: 80,
                onChanged: (v) => _update(_config.copyWith(safeDistance: v)),
              ),
              _buildSliderTile(
                label: 'Durasi Peringatan',
                valueText: '${_config.warningDuration.toStringAsFixed(1)} detik',
                value: _config.warningDuration,
                min: 1,
                max: 10,
                divisions: 18,
                onChanged: (v) => _update(_config.copyWith(warningDuration: v)),
              ),
              _buildSliderTile(
                label: 'Lebar Wajah Referensi',
                valueText: '${_config.knownFaceWidth.toStringAsFixed(1)} cm',
                value: _config.knownFaceWidth,
                min: 10,
                max: 20,
                divisions: 20,
                onChanged: (v) => _update(_config.copyWith(knownFaceWidth: v)),
              ),
              _buildSliderTile(
                label: 'Focal Length Kamera',
                valueText: _config.focalLength.toStringAsFixed(0),
                value: _config.focalLength.clamp(200, 1500),
                min: 200,
                max: 1500,
                divisions: 130,
                onChanged: (v) => _update(_config.copyWith(focalLength: v)),
              ),
              const SizedBox(height: 12),
              Container(
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: const Color(0xFFF1F5F9),
                  borderRadius: BorderRadius.circular(12),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text(
                      'Kalibrasi Cepat Focal Length',
                      style: TextStyle(
                        fontWeight: FontWeight.w600,
                        color: Color(0xFF0F172A),
                      ),
                    ),
                    const SizedBox(height: 4),
                    const Text(
                      'Posisikan wajah pada jarak tertentu (mis. 40 cm), lalu tekan Kalibrasi.',
                      style: TextStyle(fontSize: 12, color: Color(0xFF475569)),
                    ),
                    const SizedBox(height: 10),
                    Row(
                      children: [
                        Expanded(
                          child: TextField(
                            controller: _actualDistanceController,
                            keyboardType: const TextInputType.numberWithOptions(
                              decimal: true,
                            ),
                            decoration: const InputDecoration(
                              labelText: 'Jarak Aktual (cm)',
                              isDense: true,
                              border: OutlineInputBorder(),
                            ),
                          ),
                        ),
                        const SizedBox(width: 10),
                        ElevatedButton(
                          onPressed: _calibrateFocalLength,
                          style: ElevatedButton.styleFrom(
                            backgroundColor: const Color(0xFF0F172A),
                            foregroundColor: Colors.white,
                            padding: const EdgeInsets.symmetric(
                              horizontal: 16,
                              vertical: 14,
                            ),
                          ),
                          child: const Text('Kalibrasi'),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildSliderTile({
    required String label,
    required String valueText,
    required double value,
    required double min,
    required double max,
    required int divisions,
    required ValueChanged<double> onChanged,
  }) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          mainAxisAlignment: MainAxisAlignment.spaceBetween,
          children: [
            Text(
              label,
              style: const TextStyle(
                fontWeight: FontWeight.w500,
                color: Color(0xFF334155),
              ),
            ),
            Text(
              valueText,
              style: const TextStyle(
                fontWeight: FontWeight.bold,
                color: Color(0xFF0F172A),
              ),
            ),
          ],
        ),
        Slider(
          value: value,
          min: min,
          max: max,
          divisions: divisions,
          onChanged: onChanged,
        ),
      ],
    );
  }
}
