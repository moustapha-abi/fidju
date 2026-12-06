import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

/// Pied touchable du bandeau « Hors réseau » : le mot « Voir » (jaune sur fond
/// `#262626`) et un chevron. Il ouvre l'écran « En attente d'envoi » (proposition 34).
class StripSeeLink extends StatelessWidget {
  const StripSeeLink({super.key, required this.label}) : assert(label != '');

  final String label;

  @override
  Widget build(BuildContext context) => Row(
    mainAxisSize: MainAxisSize.min,
    children: <Widget>[
      Text(
        label,
        style: FidjuTypography.of(context).bodyMedium!.copyWith(
          color: FidjuColors.yellow,
          fontSize: 14.5,
          fontWeight: FontWeight.w800,
          decoration: TextDecoration.underline,
          decorationColor: FidjuColors.yellow,
        ),
      ),
      const ExcludeSemantics(
        child: Icon(Icons.chevron_right, color: FidjuColors.yellow, size: 24),
      ),
    ],
  );
}
