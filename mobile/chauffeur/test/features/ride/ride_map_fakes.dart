import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_approach_map.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;

/// Point fictif de prise en charge, à Ziguinchor.
const RidePoint demoPickup = RidePoint(lat: 12.5732, lng: -16.2681);

/// Carte factice injectée à la place de la carte native : un fond dessiné, et les paramètres
/// reçus gardés pour le test.
class FakeRideMap {
  /// Si vrai, la carte signale aussitôt qu'elle ne peut pas s'afficher.
  bool failing = false;

  final List<RideMapParams> built = <RideMapParams>[];

  RideMapParams get last => built.last;

  List<Override> get overrides => <Override>[
    rideMapBuilderProvider.overrideWithValue((BuildContext context, RideMapParams params) {
      built.add(params);
      if (failing) params.onUnavailable();
      return const CustomPaint(
        key: ValueKey<String>('fake-ride-map'),
        painter: _StreetsPainter(),
        child: SizedBox.expand(),
      );
    }),
  ];
}

/// Quelques rues fictives, pour que les captures montrent où se trouve la carte.
class _StreetsPainter extends CustomPainter {
  const _StreetsPainter();

  @override
  void paint(Canvas canvas, Size size) {
    final Paint street = Paint()
      ..color = Colors.white
      ..strokeWidth = 10;
    final Offset center = size.center(Offset.zero);
    for (final double dy in <double>[-90, 0, 90]) {
      canvas.drawLine(center + Offset(-size.width, dy + 30), center + Offset(size.width, dy - 30), street);
    }
    for (final double dx in <double>[-110, 0, 120]) {
      canvas.drawLine(center + Offset(dx - 40, -size.height), center + Offset(dx + 40, size.height), street);
    }
  }

  @override
  bool shouldRepaint(_StreetsPainter oldDelegate) => false;
}
