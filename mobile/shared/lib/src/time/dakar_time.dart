import 'package:intl/date_symbol_data_local.dart';
import 'package:intl/intl.dart';
import 'package:timezone/data/latest.dart' as tz_data;
import 'package:timezone/timezone.dart' as tz;

/// Heure de Dakar (`Africa/Dakar`), quel que soit le fuseau de l'appareil
/// (ADR 0015). Les instants sont stockés et échangés en UTC ; la conversion
/// passe par la base IANA embarquée, sans supposer que Dakar égale UTC.
///
/// Appeler [ensureInitialized] une fois au démarrage de l'app (et dans les
/// tests) avant toute conversion.
abstract final class DakarTime {
  static const String zoneName = 'Africa/Dakar';

  static bool _ready = false;

  /// Charge la base des fuseaux et les formats français.
  static Future<void> ensureInitialized() async {
    if (_ready) return;
    tz_data.initializeTimeZones();
    await initializeDateFormatting('fr');
    _ready = true;
  }

  static void _check() {
    if (!_ready) {
      throw StateError('DakarTime.ensureInitialized() doit être appelée avant usage.');
    }
  }

  /// L'instant [instant] (n'importe quel fuseau) en heure de Dakar.
  static tz.TZDateTime toDakar(DateTime instant) {
    _check();
    return tz.TZDateTime.from(instant.toUtc(), tz.getLocation(zoneName));
  }

  /// Heure au format 24 h, par exemple `10:42`.
  static String formatTime(DateTime instant) =>
      DateFormat('HH:mm', 'fr').format(toDakar(instant));

  /// Date au format `JJ/MM/AAAA`, par exemple `23/10/2026`.
  static String formatDate(DateTime instant) =>
      DateFormat('dd/MM/yyyy', 'fr').format(toDakar(instant));

  /// Date et heure : `23/10/2026 · 10:42` (charte, section 3).
  static String formatDateTime(DateTime instant) =>
      '${formatDate(instant)} · ${formatTime(instant)}';
}
