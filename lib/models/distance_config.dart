enum DistanceStatus {
  stopped,
  starting,
  noFace,
  safe,
  tooClose,
  warning,
  cameraError,
}

class DistanceConfig {
  final double safeDistance; // cm
  final double warningDuration; // detik
  final double knownFaceWidth; // cm
  final double focalLength;

  const DistanceConfig({
    this.safeDistance = 40.0,
    this.warningDuration = 3.0,
    this.knownFaceWidth = 14.0,
    this.focalLength = 500.0,
  });

  DistanceConfig copyWith({
    double? safeDistance,
    double? warningDuration,
    double? knownFaceWidth,
    double? focalLength,
  }) {
    return DistanceConfig(
      safeDistance: safeDistance ?? this.safeDistance,
      warningDuration: warningDuration ?? this.warningDuration,
      knownFaceWidth: knownFaceWidth ?? this.knownFaceWidth,
      focalLength: focalLength ?? this.focalLength,
    );
  }
}
