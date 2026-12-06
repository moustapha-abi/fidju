import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

/// Geste principal des écrans de course (maquette du chauffeur en portrait,
/// ADR 0058) : jaune à texte noir, 72 dp au moins, pleine largeur.
///
/// Un geste clé ([keyGesture], « Terminer la course ») fait 96 dp (charte).
///
/// Un bouton secondaire ([secondary]) est à contour blanc sur le panneau noir, 64 dp,
/// placé sous le geste principal (charte : « Un geste principal par écran »).
///
/// Un bouton blanc ([light]) est un geste qui ne doit pas passer pour le geste principal
/// de l'écran : « Encaisser en espèces » pendant l'attente du paiement Wave (maquette
/// `btn-blanc`, ADR 0058), texte noir sur fond blanc.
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
    this.secondary = false,
    this.light = false,
  }) : assert(label != ''),
       assert(!(secondary && keyGesture)),
       assert(!(secondary && light));

  final String label;

  /// `null` : bouton inactif.
  final VoidCallback? onPressed;
  final IconData? icon;

  /// Action en cours : le bouton est inactif et un anneau précède le libellé.
  final bool busy;

  /// Geste clé de la course : 96 dp au lieu de 72 dp.
  final bool keyGesture;

  /// Bouton secondaire : contour blanc, fond du panneau, 64 dp.
  final bool secondary;

  /// Bouton blanc à texte noir (geste qui n'est pas le geste principal de l'écran).
  final bool light;

  /// Hauteur d'un bouton secondaire (charte, gabarit « course »).
  static const double secondaryHeight = 64;

  /// Hauteur d'un geste clé (charte, gabarit « course »).
  static const double keyGestureHeight = 96;

  @override
  Widget build(BuildContext context) {
    final bool disabled = onPressed == null;
    final (Color background, Color foreground) = switch ((secondary, disabled)) {
      // Charte : inactif sur fond sombre, fond `#262626`, texte `#A9ACA3`, contour `#3A3A3A`.
      (true, true) => (const Color(0xFF262626), const Color(0xFFA9ACA3)),
      (true, false) => (FidjuColors.black, FidjuColors.white),
      (false, true) => (FidjuColors.gray200, FidjuColors.gray600),
      (false, false) => (light ? FidjuColors.white : FidjuColors.yellow, FidjuColors.black),
    };
    final TextStyle textStyle = FidjuTypography.of(context).labelLarge!.copyWith(color: foreground);
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: WidgetStatePropertyAll(Size(
            double.infinity,
            keyGesture
                ? keyGestureHeight
                : secondary
                ? secondaryHeight
                : FidjuMetrics.buttonHeight(context),
          )),
        padding: const WidgetStatePropertyAll(
          EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.md),
        ),
        backgroundColor: WidgetStatePropertyAll(background),
        foregroundColor: WidgetStatePropertyAll(foreground),
        textStyle: WidgetStatePropertyAll(textStyle),
        side: WidgetStatePropertyAll(
          secondary
              ? BorderSide(color: disabled ? const Color(0xFF3A3A3A) : FidjuColors.white, width: 2)
              : disabled
              ? const BorderSide(color: FidjuColors.gray600, width: 2)
              : BorderSide.none,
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
