import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

/// Geste principal des écrans de course (maquette du chauffeur en portrait,
/// ADR 0058) : jaune à texte noir, 72 dp au moins, pleine largeur.
///
/// Un geste clé ([keyGesture], « Terminer la course ») fait 96 dp (charte).
///
/// Inactif, il est grisé et cerclé, l'état ne repose pas sur la couleur seule.
/// En cours d'envoi ([busy]) il est inactif et un anneau précède le libellé.
class RideButton extends StatelessWidget {
  const RideButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.icon,
    this.busy = false,
    this.keyGesture = false,
  }) : assert(label != '');

  final String label;

  /// `null` : bouton inactif.
  final VoidCallback? onPressed;
  final IconData? icon;

  /// Action en cours : le bouton est inactif et un anneau précède le libellé.
  final bool busy;

  /// Geste clé de la course : 96 dp au lieu de 72 dp.
  final bool keyGesture;

  /// Hauteur d'un geste clé (charte, gabarit « course »).
  static const double keyGestureHeight = 96;

  @override
  Widget build(BuildContext context) {
    final bool disabled = onPressed == null;
    final (Color background, Color foreground) = disabled
        ? (FidjuColors.gray200, FidjuColors.gray600)
        : (FidjuColors.yellow, FidjuColors.black);
    final TextStyle textStyle = FidjuTypography.of(context).labelLarge!.copyWith(color: foreground);
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: WidgetStatePropertyAll(Size(
            double.infinity,
            keyGesture ? keyGestureHeight : FidjuMetrics.buttonHeight(context),
          )),
        padding: const WidgetStatePropertyAll(
          EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.md),
        ),
        backgroundColor: WidgetStatePropertyAll(background),
        foregroundColor: WidgetStatePropertyAll(foreground),
        textStyle: WidgetStatePropertyAll(textStyle),
        side: WidgetStatePropertyAll(
          disabled ? const BorderSide(color: FidjuColors.gray600, width: 2) : BorderSide.none,
        ),
        shape: WidgetStatePropertyAll(
          RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.button)),
        ),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        mainAxisAlignment: MainAxisAlignment.center,
        children: <Widget>[
          if (busy) ...<Widget>[
            // Disque noir : garde l'anneau jaune identifiable (contraste > 3).
            ExcludeSemantics(
              child: Container(
                padding: const EdgeInsets.all(FidjuSpacing.xs),
                decoration: const BoxDecoration(color: FidjuColors.black, shape: BoxShape.circle),
                child: const SizedBox.square(
                  dimension: 20,
                  child: CircularProgressIndicator(
                    color: FidjuColors.yellow,
                    backgroundColor: FidjuColors.black,
                    strokeWidth: 3,
                  ),
                ),
              ),
            ),
            const SizedBox(width: FidjuSpacing.sm),
          ] else if (icon != null) ...<Widget>[
            ExcludeSemantics(child: Icon(icon, size: keyGesture ? 30 : 24)),
            const SizedBox(width: FidjuSpacing.sm),
          ],
          Flexible(child: Text(label, textAlign: TextAlign.center, style: textStyle)),
        ],
      ),
    );
  }
}
