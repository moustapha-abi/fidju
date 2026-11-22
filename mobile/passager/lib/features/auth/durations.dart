import '../../l10n/generated/app_localizations.dart';

/// Durée restante lisible (« 4 minutes », « 1 minute et 30 secondes », « 42 secondes »), arrondie à la
/// seconde supérieure, d'après les textes de l'app.
String formatRemaining(AppLocalizations l10n, Duration remaining) {
  final int total = remaining.isNegative ? 0 : (remaining.inMilliseconds + 999) ~/ 1000;
  final int minutes = total ~/ 60;
  final int seconds = total % 60;
  if (minutes == 0) return l10n.durationSeconds(seconds);
  if (seconds == 0) return l10n.durationMinutes(minutes);
  return l10n.durationJoin(l10n.durationMinutes(minutes), l10n.durationSeconds(seconds));
}
