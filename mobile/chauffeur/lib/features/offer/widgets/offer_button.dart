import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

/// Hauteur du geste principal « Accepter » (ADR 0058).
const double offerPrimaryHeight = 72;

/// Hauteur du geste secondaire « Refuser » (ADR 0058).
const double offerSecondaryHeight = 64;

/// Fond d'un bouton inactif sur le panneau noir.
const Color _disabledBackground = Color(0xFF262626);

/// Texte d'un bouton inactif : contraste de 7 environ avec le fond inactif.
const Color _disabledForeground = Color(0xFFB0B3AA);

/// Bouton de l'écran de la course proposée, posé sur le panneau noir de la
/// maquette : « Accepter » en jaune (principal), « Refuser » à contour blanc.
///
/// Inactif, il est grisé et son contour s'éteint : l'état ne repose pas sur la
/// couleur seule, la raison est écrite juste au-dessus par l'écran.
class OfferButton extends StatelessWidget {
  const OfferButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.primary = false,
    this.busy = false,
  }) : assert(label != '');

  final String label;

  /// `null` : bouton inactif.
  final VoidCallback? onPressed;

  /// Geste principal : jaune, 72 dp. Sinon contour blanc, 64 dp.
  final bool primary;

  /// Envoi en cours : le bouton est inactif et un anneau précède le libellé.
  final bool busy;

  @override
  Widget build(BuildContext context) {
    final bool disabled = onPressed == null;
    final (Color background, Color foreground, Color? border) = disabled
        ? (_disabledBackground, _disabledForeground, FidjuColors.gray600)
        : primary
        ? (FidjuColors.yellow, FidjuColors.black, null)
        : (FidjuColors.black, FidjuColors.white, FidjuColors.white);
    final TextStyle textStyle = FidjuTypography.of(context).labelLarge!.copyWith(color: foreground);
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: WidgetStatePropertyAll(
          Size(double.infinity, primary ? offerPrimaryHeight : offerSecondaryHeight),
        ),
        padding: const WidgetStatePropertyAll(
          EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.md),
        ),
        backgroundColor: WidgetStatePropertyAll(background),
        foregroundColor: WidgetStatePropertyAll(foreground),
        textStyle: WidgetStatePropertyAll(textStyle),
        side: WidgetStatePropertyAll(
          border == null ? BorderSide.none : BorderSide(color: border, width: 2),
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
            ExcludeSemantics(
              child: SizedBox.square(
                dimension: 24,
                child: CircularProgressIndicator(
                  color: primary ? FidjuColors.yellow : FidjuColors.white,
                  backgroundColor: _disabledBackground,
                  strokeWidth: 3,
                ),
              ),
            ),
            const SizedBox(width: FidjuSpacing.sm),
          ],
          Flexible(child: Text(label, textAlign: TextAlign.center, style: textStyle)),
        ],
      ),
    );
  }
}
