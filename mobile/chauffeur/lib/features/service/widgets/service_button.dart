import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';

enum ServiceButtonKind {
  /// Geste principal de l'écran : jaune, 72 dp.
  primary,

  /// Action secondaire : blanc à contour noir, 64 dp.
  secondary,
}

/// Bouton des écrans de service de l'app chauffeur (maquette du chauffeur en
/// portrait, ADR 0058 : 72 dp pour le geste principal, 64 dp pour le reste).
///
/// Inactif, il est grisé et cerclé : l'état ne repose pas sur la couleur seule,
/// la raison est écrite juste au-dessus par l'écran (`ReasonLine`). Le composant
/// partagé `FidjuButton` place la raison sous le bouton ; la consigne du contrôle
/// avant service (ADR 0060) la veut au-dessus, d'où ce bouton.
class ServiceButton extends StatelessWidget {
  const ServiceButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.kind = ServiceButtonKind.primary,
    this.icon,
    this.leading,
    this.busy = false,
    this.keyGesture = false,
    this.caption,
  }) : assert(label != '');

  final String label;

  /// `null` : bouton inactif.
  final VoidCallback? onPressed;
  final ServiceButtonKind kind;
  final IconData? icon;

  /// Pictogramme dessiné (par exemple `TricycleIcon`), à la place de `icon`. Il prend
  /// la couleur du bouton par le thème d'icône.
  final Widget? leading;

  /// Action en cours : le bouton est inactif et un anneau précède le libellé.
  final bool busy;

  /// Geste clé (« Course hélée », ADR 0058) : 96 dp au lieu de 72 dp.
  final bool keyGesture;

  /// Sous-titre sous le libellé (« Démarrer la course »).
  final String? caption;

  /// Hauteur d'un geste clé (charte, gabarit « course »).
  static const double keyGestureHeight = 96;

  @override
  Widget build(BuildContext context) {
    final bool disabled = onPressed == null;
    final bool primary = kind == ServiceButtonKind.primary;
    final (Color background, Color foreground) = disabled
        ? (FidjuColors.gray200, FidjuColors.gray600)
        : primary
        ? (FidjuColors.yellow, FidjuColors.black)
        : (FidjuColors.white, FidjuColors.black);
    final TextStyle textStyle = FidjuTypography.of(context).labelLarge!.copyWith(color: foreground);
    final double minHeight = keyGesture
        ? keyGestureHeight
        : primary
        ? FidjuMetrics.buttonHeight(context)
        : FidjuMetrics.touchTarget(context);
    final Color? border = disabled
        ? FidjuColors.gray600
        : primary
        ? null
        : FidjuColors.black;
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: WidgetStatePropertyAll(Size(double.infinity, minHeight)),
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
          ] else if (leading != null) ...<Widget>[
            ExcludeSemantics(child: leading!),
            const SizedBox(width: FidjuSpacing.sm),
          ] else if (icon != null) ...<Widget>[
            ExcludeSemantics(child: Icon(icon, size: keyGesture ? 36 : 24)),
            const SizedBox(width: FidjuSpacing.sm),
          ],
          Flexible(
            child: caption == null
                ? Text(label, textAlign: TextAlign.center, style: textStyle)
                : Column(
                    mainAxisSize: MainAxisSize.min,
                    children: <Widget>[
                      Text(label, textAlign: TextAlign.center, style: textStyle),
                      Text(
                        caption!,
                        textAlign: TextAlign.center,
                        style: FidjuTypography.of(context).bodyMedium!.copyWith(color: foreground),
                      ),
                    ],
                  ),
          ),
        ],
      ),
    );
  }
}

/// Raison écrite au-dessus d'un bouton : pictogramme et phrase, annoncée par les
/// lecteurs d'écran quand elle change.
class ReasonLine extends StatelessWidget {
  const ReasonLine({super.key, required this.text, this.done = false}) : assert(text != '');

  final String text;

  /// Vrai quand la condition est remplie : pictogramme de validation.
  final bool done;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        ExcludeSemantics(
          child: Icon(
            done ? Icons.check_circle_outline : Icons.info_outline,
            size: 24,
            color: done ? FidjuColors.green : FidjuColors.black,
          ),
        ),
        const SizedBox(width: FidjuSpacing.md),
        Expanded(
          child: Text(
            text,
            style: FidjuTypography.of(context).bodyMedium!.copyWith(fontWeight: FontWeight.w600),
          ),
        ),
      ],
    ),
  );
}
