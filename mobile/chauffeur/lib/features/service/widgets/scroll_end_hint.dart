import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

/// Clé de l'ombre posée en bas d'une zone qui défile.
const Key scrollEndHintKey = ValueKey<String>('scroll-end-hint');

/// Pose une ombre en bas de [child] tant qu'il reste du contenu à faire défiler
/// sous le pli : le chauffeur voit qu'il y a une suite. L'ombre disparaît quand la
/// zone est en bout ; elle ne capte aucun geste.
class ScrollEndHint extends StatefulWidget {
  const ScrollEndHint({super.key, required this.child});

  /// Zone qui défile (un `SingleChildScrollView`).
  final Widget child;

  @override
  State<ScrollEndHint> createState() => _ScrollEndHintState();
}

class _ScrollEndHintState extends State<ScrollEndHint> {
  /// Vrai quand du contenu reste sous le bas de la zone.
  bool _more = false;

  bool _onNotification(Notification notification) {
    // Les mesures arrivent au premier affichage (changement de taille compris) et à
    // chaque défilement ; seul l'axe vertical compte.
    final ScrollMetrics? metrics = switch (notification) {
      ScrollMetricsNotification(:final ScrollMetrics metrics) => metrics,
      ScrollNotification(:final ScrollMetrics metrics) => metrics,
      _ => null,
    };
    if (metrics == null || metrics.axis != Axis.vertical) return false;
    final bool more = metrics.extentAfter > 1;
    if (more != _more && mounted) setState(() => _more = more);
    return false;
  }

  @override
  Widget build(BuildContext context) => NotificationListener<Notification>(
    onNotification: _onNotification,
    child: Stack(
      children: <Widget>[
        Positioned.fill(child: widget.child),
        if (_more)
          Positioned(
            left: 0,
            right: 0,
            bottom: 0,
            height: 24,
            child: IgnorePointer(
              child: DecoratedBox(
                key: scrollEndHintKey,
                decoration: BoxDecoration(
                  gradient: LinearGradient(
                    begin: Alignment.topCenter,
                    end: Alignment.bottomCenter,
                    colors: <Color>[
                      FidjuColors.black.withValues(alpha: 0),
                      FidjuColors.black.withValues(alpha: 0.16),
                    ],
                  ),
                ),
              ),
            ),
          ),
      ],
    ),
  );
}
