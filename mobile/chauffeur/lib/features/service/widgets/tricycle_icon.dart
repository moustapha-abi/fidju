import 'package:flutter/material.dart';

/// Pictogramme « tricycle » du prototype (`docs/design/prototype/js/icones.js`) :
/// grille 24 x 24, trait de 2, extrémités et jonctions arrondies, sans remplissage.
///
/// Prend la couleur du thème d'icône (celle du bouton qui le porte) et la taille
/// demandée, comme un `Icon`.
class TricycleIcon extends StatelessWidget {
  const TricycleIcon({super.key, this.size = 24});

  final double size;

  @override
  Widget build(BuildContext context) {
    final Color color = IconTheme.of(context).color ?? DefaultTextStyle.of(context).style.color!;
    return SizedBox.square(
      dimension: size,
      child: CustomPaint(painter: TricyclePainter(color)),
    );
  }
}

/// Dessine le tracé du prototype, mis à l'échelle de la zone de peinture.
class TricyclePainter extends CustomPainter {
  const TricyclePainter(this.color);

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
    canvas
      ..drawCircle(const Offset(6, 17.5), 2.5, paint)
      ..drawCircle(const Offset(18, 17.5), 2.5, paint);
    final Path body = Path()
      ..moveTo(3.5, 17.5)
      ..lineTo(3.5, 9.5)
      ..arcToPoint(const Offset(6.5, 6.5), radius: const Radius.circular(3))
      ..lineTo(14, 6.5)
      ..lineTo(17.5, 12)
      ..lineTo(21, 12)
      ..lineTo(21, 17.5)
      ..lineTo(20.5, 17.5);
    final Path axle = Path()
      ..moveTo(8.5, 17.5)
      ..lineTo(15.5, 17.5);
    final Path windscreen = Path()
      ..moveTo(14, 6.5)
      ..lineTo(14, 12)
      ..lineTo(17.5, 12);
    final Path seat = Path()
      ..moveTo(8, 6.5)
      ..lineTo(8, 12)
      ..lineTo(14, 12);
    canvas
      ..drawPath(body, paint)
      ..drawPath(axle, paint)
      ..drawPath(windscreen, paint)
      ..drawPath(seat, paint);
  }

  @override
  bool shouldRepaint(TricyclePainter old) => old.color != color;
}
