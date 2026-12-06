import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

/// Bouton Danger de la charte (rouge `#B42318`, texte blanc, contraste 6,57),
/// réservé à l'alerte de sécurité.
///
/// « Envoyer l'alerte » ([keyGesture]) fait 96 dp, comme un geste clé : c'est un geste
/// de sécurité (maquette, proposition 29 du README du dossier `docs/design`). Le bouton
/// « Alerte » de la course fait 64 dp et reste le dernier de l'écran.
///
/// Inactif, il est grisé et cerclé : l'état ne repose pas sur la couleur seule, la
/// raison est écrite juste au-dessus par l'écran. En cours d'envoi ([busy]) il est
/// inactif et un anneau précède le libellé.
class AlertDangerButton extends StatelessWidget {
  const AlertDangerButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.icon = Icons.warning_amber_rounded,
    this.keyGesture = false,
    this.busy = false,
    this.onDark = false,
  }) : assert(label != '');

  final String label;

  /// `null` : bouton inactif.
  final VoidCallback? onPressed;
  final IconData icon;

  /// 96 dp au lieu de 64 dp.
  final bool keyGesture;

  /// Action en cours : le bouton est inactif et un anneau précède le libellé.
  final bool busy;

  /// Posé sur le panneau noir de la course (inactif sur fond sombre).
  final bool onDark;

  /// Hauteur d'un geste clé (charte, gabarit « formulaire »).
  static const double keyGestureHeight = 96;

  /// Hauteur d'une action secondaire (charte, gabarit « course »).
  static const double regularHeight = 64;

  @override
  Widget build(BuildContext context) {
    // En cours d'envoi, le bouton reste rouge : seul l'anneau dit qu'il travaille.
    final bool disabled = onPressed == null && !busy;
    final (Color background, Color foreground) = !disabled
        ? (FidjuColors.red, FidjuColors.white)
        : onDark
        ? (const Color(0xFF262626), const Color(0xFFA9ACA3))
        : (FidjuColors.gray200, FidjuColors.gray600);
    final TextStyle textStyle = FidjuTypography.of(context).labelLarge!.copyWith(color: foreground);
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: WidgetStatePropertyAll(
          Size(double.infinity, keyGesture ? keyGestureHeight : regularHeight),
        ),
        padding: const WidgetStatePropertyAll(
          EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.md),
        ),
        backgroundColor: WidgetStatePropertyAll(background),
        foregroundColor: WidgetStatePropertyAll(foreground),
        textStyle: WidgetStatePropertyAll(textStyle),
        side: WidgetStatePropertyAll(
          disabled
              ? BorderSide(color: onDark ? const Color(0xFF3A3A3A) : FidjuColors.gray600, width: 2)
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
            // Disque blanc : l'anneau rouge reste identifiable sur le bouton rouge.
            ExcludeSemantics(
              child: Container(
                padding: const EdgeInsets.all(FidjuSpacing.xs),
                decoration: const BoxDecoration(color: FidjuColors.white, shape: BoxShape.circle),
                child: const SizedBox.square(
                  dimension: 20,
                  child: CircularProgressIndicator(
                    color: FidjuColors.red,
                    backgroundColor: FidjuColors.redLight,
                    strokeWidth: 3,
                  ),
                ),
              ),
            ),
            const SizedBox(width: FidjuSpacing.sm),
          ] else ...<Widget>[
            ExcludeSemantics(child: Icon(icon, size: keyGesture ? 36 : 24)),
            const SizedBox(width: FidjuSpacing.sm),
          ],
          Flexible(child: Text(label, textAlign: TextAlign.center, style: textStyle)),
        ],
      ),
    );
  }
}
