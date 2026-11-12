import 'package:flutter/material.dart';

import 'fidju_colors.dart';
import 'fidju_metrics.dart';
import 'fidju_typography.dart';

/// Libellé au-dessus du champ ; message d'erreur fourni par l'appelant.
class FidjuTextField extends StatelessWidget {
  const FidjuTextField({
    super.key,
    required this.label,
    required this.icon,
    this.controller,
    this.focusNode,
    this.hintText,
    this.errorText,
    this.onChanged,
    this.onSubmitted,
    this.keyboardType,
    this.textInputAction,
    this.obscureText = false,
  }) : assert(label != '');

  final String label;
  final IconData icon;
  final TextEditingController? controller;
  final FocusNode? focusNode;
  final String? hintText;
  final String? errorText;
  final ValueChanged<String>? onChanged;
  final ValueChanged<String>? onSubmitted;
  final TextInputType? keyboardType;
  final TextInputAction? textInputAction;
  final bool obscureText;

  @override
  Widget build(BuildContext context) {
    final bool hasError = errorText != null;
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
          label: label,
          child: TextField(
            controller: controller,
            focusNode: focusNode,
            onChanged: onChanged,
            onSubmitted: onSubmitted,
            keyboardType: keyboardType,
            textInputAction: textInputAction,
            obscureText: obscureText,
            style: FidjuTypography.of(context).bodyLarge,
            decoration: InputDecoration(
              constraints: BoxConstraints(minHeight: FidjuMetrics.fieldHeight(context)),
              isDense: true,
              contentPadding: const EdgeInsets.symmetric(
                vertical: FidjuSpacing.md, horizontal: FidjuSpacing.lg,
              ),
              hintText: hintText,
              hintStyle: FidjuTypography.of(context).bodyLarge!.copyWith(color: FidjuColors.gray600),
              prefixIcon: ExcludeSemantics(child: Icon(icon, color: FidjuColors.gray600)),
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
