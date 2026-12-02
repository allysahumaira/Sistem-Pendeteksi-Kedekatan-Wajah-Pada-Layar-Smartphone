import 'package:flutter/material.dart';

class FaceOverlayData {
  final Offset leftPoint;
  final Offset rightPoint;
  final Size imageSize;
  final int rotationDegrees;
  final bool isFrontCamera;

  const FaceOverlayData({
    required this.leftPoint,
    required this.rightPoint,
    required this.imageSize,
    required this.rotationDegrees,
    required this.isFrontCamera,
  });
}

class FaceMeshPainter extends CustomPainter {
  final FaceOverlayData? overlay;

  const FaceMeshPainter({required this.overlay});

  @override
  void paint(Canvas canvas, Size size) {
    final data = overlay;
    if (data == null) return;

    final p1 = _translatePoint(data.leftPoint, data, size);
    final p2 = _translatePoint(data.rightPoint, data, size);

    final linePaint = Paint()
      ..color = Colors.yellow
      ..strokeWidth = 2.5
      ..style = PaintingStyle.stroke;

    final pointPaint = Paint()
      ..color = Colors.yellow
      ..style = PaintingStyle.fill;

    canvas.drawLine(p1, p2, linePaint);
    canvas.drawCircle(p1, 6.0, pointPaint);
    canvas.drawCircle(p2, 6.0, pointPaint);
  }

  Offset _translatePoint(
    Offset point,
    FaceOverlayData data,
    Size canvasSize,
  ) {
    final isRotated = data.rotationDegrees == 90 || data.rotationDegrees == 270;

    final double effectiveImageWidth =
        isRotated ? data.imageSize.height : data.imageSize.width;
    final double effectiveImageHeight =
        isRotated ? data.imageSize.width : data.imageSize.height;

    if (effectiveImageWidth <= 0 || effectiveImageHeight <= 0) {
      return Offset.zero;
    }

    final double scaleX = canvasSize.width / effectiveImageWidth;
    final double scaleY = canvasSize.height / effectiveImageHeight;

    double x = point.dx * scaleX;
    final double y = point.dy * scaleY;

    if (data.isFrontCamera) {
      x = canvasSize.width - x;
    }

    return Offset(x, y);
  }

  @override
  bool shouldRepaint(covariant FaceMeshPainter oldDelegate) {
    return oldDelegate.overlay != overlay;
  }
}
