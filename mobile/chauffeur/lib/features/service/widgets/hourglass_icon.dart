import 'package:flutter/material.dart';

/// Pictogramme « attente » (sablier) du prototype (`docs/design/prototype/js/icones.js`,
/// clé `attente`) : grille 24 x 24, trait de 2, extrémités et jonctions arrondies, sans
/// remplissage.
///
/// Prend la couleur du thème d'icône (celle de la pastille ou du bouton qui le porte) et
/// la taille demandée, comme un `Icon`.
class HourglassIcon extends StatelessWidget {
  const HourglassIcon({super.key, this.size = 24});

  final double size;

  @override
  Widget build(BuildContext context) {
    final Color color = IconTheme.of(context).color ?? DefaultTextStyle.of(context).style.color!;
    return SizedBox.square(
      dimension: size,
      child: CustomPaint(painter: HourglassPainter(color)),
    );
  }
}

/// Dessine le tracé du prototype, mis à l'échelle de la zone de peinture.
class HourglassPainter extends CustomPainter {
  const HourglassPainter(this.color);

  final Color color;

  @override
  void paint(Canvas canvas, Size size) {
    canvas.scale(size.width / 24, size.height / 24);
    final Paint paint = Paint()
      ..color = color
      ..style = PaintingStyle.stroke
      ..strokeWidth = 2
      ..strokeCap = StrokeCap.round
      ..strokeJoin = StrokeJoin.round;
    // M7 3h10 M7 21h10
    final Path bars = Path()
      ..moveTo(7, 3)
      ..lineTo(17, 3)
      ..moveTo(7, 21)
      ..lineTo(17, 21);
    // M8 3v3.5L12 11l4-4.5V3 M8 21v-3.5L12 13l4 4.5V21
    final Path glass = Path()
      ..moveTo(8, 3)
      ..lineTo(8, 6.5)
      ..lineTo(12, 11)
      ..lineTo(16, 6.5)
      ..lineTo(16, 3)
      ..moveTo(8, 21)
      ..lineTo(8, 17.5)
      ..lineTo(12, 13)
      ..lineTo(16, 17.5)
      ..lineTo(16, 21);
    canvas
      ..drawPath(bars, paint)
      ..drawPath(glass, paint);
  }

  @override
  bool shouldRepaint(HourglassPainter old) => old.color != color;
}
