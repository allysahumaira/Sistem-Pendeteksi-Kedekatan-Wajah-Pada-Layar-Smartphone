import 'dart:math' as math;
import 'dart:ui';

class DistanceCalculator {
  static const int leftFaceIndex = 234;
  static const int rightFaceIndex = 454;

  /// Menghitung jarak Euclidean antar dua titik dalam satuan pixel.
  static double calculatePixelDistance(Offset p1, Offset p2) {
    final dx = p1.dx - p2.dx;
    final dy = p1.dy - p2.dy;
    return math.sqrt(dx * dx + dy * dy);
  }

  /// Mengestimasi jarak wajah ke kamera (cm) menggunakan model pinhole camera.
  static double estimateDistance({
    required double faceWidthPixels,
    required double knownFaceWidth,
    required double focalLength,
  }) {
    if (faceWidthPixels <= 0) return 0;
    return (knownFaceWidth * focalLength) / faceWidthPixels;
  }

  /// Menghitung focal length kamera berdasarkan jarak aktual yang diketahui.
  static double calibrateFocalLength({
    required double actualDistanceCm,
    required double faceWidthPixels,
    required double knownFaceWidth,
  }) {
    if (knownFaceWidth <= 0 || faceWidthPixels <= 0 || actualDistanceCm <= 0) {
      return 500.0;
    }
    return (faceWidthPixels * actualDistanceCm) / knownFaceWidth;
  }
}
