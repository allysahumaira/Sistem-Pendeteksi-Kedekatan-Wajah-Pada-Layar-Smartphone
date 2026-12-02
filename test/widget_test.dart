import 'package:flutter_test/flutter_test.dart';
import 'package:face_distance_warning/services/distance_calculator.dart';

void main() {
  group('DistanceCalculator', () {
    test('calculatePixelDistance returns Euclidean distance', () {
      final dist = DistanceCalculator.calculatePixelDistance(
        const Offset(0, 0),
        const Offset(3, 4),
      );
      expect(dist, 5.0);
    });

    test('estimateDistance matches pinhole camera formula', () {
      final dist = DistanceCalculator.estimateDistance(
        faceWidthPixels: 175.0,
        knownFaceWidth: 14.0,
        focalLength: 500.0,
      );
      expect(dist, 40.0);
    });

    test('estimateDistance returns 0 for non-positive width', () {
      expect(
        DistanceCalculator.estimateDistance(
          faceWidthPixels: 0,
          knownFaceWidth: 14.0,
          focalLength: 500.0,
        ),
        0,
      );
    });

    test('calibrateFocalLength computes expected focal length', () {
      final focal = DistanceCalculator.calibrateFocalLength(
        actualDistanceCm: 40.0,
        faceWidthPixels: 175.0,
        knownFaceWidth: 14.0,
      );
      expect(focal, 500.0);
    });
  });
}
