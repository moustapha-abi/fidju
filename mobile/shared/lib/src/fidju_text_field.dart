import 'package:flutter/material.dart';

import 'fidju_colors.dart';
import 'fidju_metrics.dart';
import 'fidju_typography.dart';

/// Libellé au-dessus du champ ; message d'erreur fourni par l'appelant.
///
/// Le message d'erreur est annoncé à son apparition et porté par la sémantique
/// du champ (indication), pour être relu quand le lecteur d'écran revient sur
/// le champ. Un champ masqué ([obscureText]) désactive la correction
/// automatique et les suggestions du clavier : un code ou un secret ne va pas
/// au dictionnaire.
class FidjuTextField extends StatelessWidget {
  const FidjuTextField({
    super.key,
    required this.label,
    required this.icon,
    this.controller,
    this.focusNode,
    this.hintText,
    this.prefixText,
    this.errorText,
    this.onChanged,
    this.onSubmitted,
    this.keyboardType,
    this.textInputAction,
    this.obscureText = false,
    this.privateInput = false,
    this.autofillHints,
    this.semanticsLabel,
  }) : assert(label != '');

  final String label;
  final IconData icon;
  final TextEditingController? controller;
  final FocusNode? focusNode;
  final String? hintText;

  /// Préfixe fixe affiché dans le champ, avant la saisie (par exemple « +221 »).
  final String? prefixText;
  final String? errorText;
  final ValueChanged<String>? onChanged;
  final ValueChanged<String>? onSubmitted;
  final TextInputType? keyboardType;
  final TextInputAction? textInputAction;
  final bool obscureText;

  /// Coupe la correction automatique et les suggestions du clavier, comme pour un
  /// champ masqué, sans masquer la saisie (numéro, code reçu par SMS).
  final bool privateInput;

  /// Indications de saisie automatique (par exemple `AutofillHints.oneTimeCode`).
  final Iterable<String>? autofillHints;

  /// Libellé lu par le lecteur d'écran, quand il doit dire plus que le libellé
  /// visible (par exemple le préfixe fixe et le nombre de chiffres).
  final String? semanticsLabel;

  @override
  Widget build(BuildContext context) {
    final bool hasError = errorText != null;
    // Le contour est dessiné autour du contenu : pour qu'il fasse la hauteur de la
    // charte (56 dp, 64 dp sur tablette) et non seulement la zone de saisie, le
    // remplissage vertical complète la hauteur d'une ligne de texte.
    final double fieldHeight = FidjuMetrics.fieldHeight(context);
    final TextStyle bodyStyle = FidjuTypography.of(context).bodyLarge!;
    final double lineHeight = (bodyStyle.fontSize ?? 16.5) * (bodyStyle.height ?? 1.35);
    final double verticalPadding = ((fieldHeight - lineHeight) / 2).clamp(FidjuSpacing.md, 64.0);
    OutlineInputBorder border(Color color) => OutlineInputBorder(
      borderRadius: BorderRadius.circular(FidjuRadii.field),
      borderSide: BorderSide(color: color, width: 2),
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      mainAxisSize: MainAxisSize.min,
      children: [
        ExcludeSemantics(child: Text(label, style: FidjuTypography.of(context).labelMedium)),
        const SizedBox(height: FidjuSpacing.sm),
        Semantics(
          label: semanticsLabel ?? label,
          hint: errorText,
          child: TextField(
            controller: controller,
            focusNode: focusNode,
            onChanged: onChanged,
            onSubmitted: onSubmitted,
            keyboardType: keyboardType,
            textInputAction: textInputAction,
            obscureText: obscureText,
            autofillHints: autofillHints,
            autocorrect: !(obscureText || privateInput),
            enableSuggestions: !(obscureText || privateInput),
            style: FidjuTypography.of(context).bodyLarge,
            decoration: InputDecoration(
              constraints: BoxConstraints(minHeight: fieldHeight),
              isDense: true,
              contentPadding: EdgeInsets.symmetric(
                vertical: verticalPadding, horizontal: FidjuSpacing.lg,
              ),
              hintText: hintText,
              hintMaxLines: 2,
              hintStyle: FidjuTypography.of(context).bodyLarge!.copyWith(color: FidjuColors.gray600),
              // Le préfixe fixe est rangé dans l'icône de tête : le préfixe natif
              // du champ reste masqué tant que le champ est vide et sans focus.
              prefixIcon: ExcludeSemantics(
                child: prefixText == null
                    ? Icon(icon, color: FidjuColors.gray600)
                    : Row(
                        mainAxisSize: MainAxisSize.min,
                        children: <Widget>[
                          const SizedBox(width: FidjuSpacing.md),
                          Icon(icon, color: FidjuColors.gray600),
                          const SizedBox(width: FidjuSpacing.sm),
                          Text(prefixText!, style: FidjuTypography.of(context).bodyLarge),
                        ],
                      ),
              ),
              prefixIconConstraints: prefixText == null
                  ? null
                  : const BoxConstraints(minWidth: 48, minHeight: 48),
              filled: true,
              fillColor: FidjuColors.gray50,
              enabledBorder: border(hasError ? FidjuColors.red : FidjuColors.gray600),
              focusedBorder: border(hasError ? FidjuColors.red : FidjuColors.black),
            ),
          ),
        ),
        if (hasError) ...[
          const SizedBox(height: FidjuSpacing.sm),
          Semantics(
            liveRegion: true,
            child: Text(errorText!, style: FidjuTypography.of(context).bodyMedium!.copyWith(
              color: FidjuColors.red,
            )),
          ),
        ],
      ],
    );
  }
}
