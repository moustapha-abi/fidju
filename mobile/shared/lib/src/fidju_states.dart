import 'package:flutter/material.dart';

import 'fidju_colors.dart';
import 'fidju_metrics.dart';
import 'fidju_typography.dart';

class OfflineBanner extends StatelessWidget {
  const OfflineBanner({super.key, required this.message}) : assert(message != '');
  final String message;

  @override
  Widget build(BuildContext context) => _Banner(
    message: message,
    icon: Icons.wifi_off_outlined,
    background: FidjuColors.black,
    foreground: FidjuColors.white,
    iconColor: FidjuColors.yellow,
  );
}

enum StatusBannerVariant { success, warning, error }

class StatusBanner extends StatelessWidget {
  const StatusBanner({super.key, required this.message, required this.variant})
    : assert(message != '');
  final String message;
  final StatusBannerVariant variant;

  @override
  Widget build(BuildContext context) {
    final (Color background, Color foreground, IconData icon) = switch (variant) {
      StatusBannerVariant.success => (FidjuColors.greenLight, FidjuColors.green, Icons.check_circle_outline),
      StatusBannerVariant.warning => (FidjuColors.yellowLight, FidjuColors.black, Icons.warning_amber_outlined),
      StatusBannerVariant.error => (FidjuColors.redLight, FidjuColors.red, Icons.error_outline),
    };
    return _Banner(
      message: message,
      icon: icon,
      background: background,
      foreground: foreground,
      iconColor: foreground,
      borderColor: variant == StatusBannerVariant.warning ? FidjuColors.yellow : null,
    );
  }
}

class _Banner extends StatelessWidget {
  const _Banner({
    required this.message, required this.icon, required this.background,
    required this.foreground, required this.iconColor, this.borderColor,
  });
  final String message;
  final IconData icon;
  final Color background;
  final Color foreground;
  final Color iconColor;
  final Color? borderColor;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    child: Container(
      padding: const EdgeInsets.all(FidjuSpacing.lg),
      decoration: BoxDecoration(
        color: background,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
        border: borderColor == null ? null : Border.all(color: borderColor!, width: 2),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          ExcludeSemantics(child: Icon(icon, color: iconColor, size: 24)),
          const SizedBox(width: FidjuSpacing.md),
          Expanded(child: Text(message, style: FidjuTypography.of(context).bodyMedium!.copyWith(color: foreground))),
        ],
      ),
    ),
  );
}

class LoadingState extends StatelessWidget {
  const LoadingState({super.key, required this.message}) : assert(message != '');
  final String message;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    child: Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        // Le disque noir garde l'anneau jaune identifiable (contraste > 3).
        ExcludeSemantics(child: Container(
          padding: const EdgeInsets.all(FidjuSpacing.sm),
          decoration: const BoxDecoration(color: FidjuColors.black, shape: BoxShape.circle),
          child: const SizedBox.square(dimension: 32, child: CircularProgressIndicator(
            color: FidjuColors.yellow, backgroundColor: FidjuColors.black, strokeWidth: 4,
          )),
        )),
        const SizedBox(height: FidjuSpacing.md),
        Text(message, textAlign: TextAlign.center, style: FidjuTypography.of(context).bodyLarge),
      ],
    ),
  );
}
