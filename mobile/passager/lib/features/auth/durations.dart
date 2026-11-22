import '../../l10n/generated/app_localizations.dart';

/// Durée restante lisible (« 4 min », « 1 min 30 s », « 42 s »), arrondie à la
/// seconde supérieure, d'après les textes de l'app.
String formatRemaining(AppLocalizations l10n, Duration remaining) {
  final int total = remaining.isNegative ? 0 : (remaining.inMilliseconds + 999) ~/ 1000;
  final int minutes = total ~/ 60;
  final int seconds = total % 60;
  if (minutes == 0) return l10n.durationSeconds(seconds);
  if (seconds == 0) return l10n.durationMinutes(minutes);
  return l10n.durationMinutesSeconds(minutes, seconds);
}
