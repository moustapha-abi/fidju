import 'package:fidju_shared/fidju_shared.dart';
import 'package:intl/intl.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../shift_models.dart';
import 'planning_models.dart';

/// Écart en jours entre le jour de Dakar de [instant] et celui de [now] (0 : même jour).
int planningDayOffset(DateTime instant, DateTime now) {
  final DateTime day = DakarTime.toDakar(instant);
  final DateTime today = DakarTime.toDakar(now);
  return DateTime.utc(day.year, day.month, day.day).difference(DateTime.utc(today.year, today.month, today.day)).inDays;
}

/// Jour du créneau : « Aujourd’hui », « Demain », sinon jour de la semaine et date
/// (« Samedi 12 décembre »), au fuseau de Dakar.
String planningDayLabel(AppLocalizations l10n, DateTime startsAt, DateTime now) {
  final int offset = planningDayOffset(startsAt, now);
  if (offset == 0) return l10n.planningToday;
  if (offset == 1) return l10n.planningTomorrow;
  final DateTime day = DakarTime.toDakar(startsAt);
  final String weekday = DateFormat('EEEE', 'fr').format(day);
  final String month = DateFormat('MMMM', 'fr').format(day);
  // « 1er » pour le premier du mois, comme l'écrit le français.
  final String number = day.day == 1 ? '1er' : '${day.day}';
  final String text = '$weekday $number $month';
  return '${text[0].toUpperCase()}${text.substring(1)}';
}

/// Heures du créneau au fuseau de Dakar : `07:00 – 15:00`, sans coupure autour du tiret.
String planningHours(PlannedShift shift) =>
    '${DakarTime.formatTime(shift.startsAt)}\u00a0–\u00a0${DakarTime.formatTime(shift.endsAt)}';

/// Tricycle du créneau : « Tricycle 02 », ou l'immatriculation sans numéro de parc.
String planningVehicle(AppLocalizations l10n, VehicleInfo vehicle) =>
    vehicle.fleetNumber == null ? vehicle.plateNumber : l10n.serviceHeaderVehicleFleet(vehicle.fleetNumber!);

/// « Dernière version reçue le 23/10 à 06:12. », date et heure de Dakar.
String planningLastReceived(AppLocalizations l10n, DateTime receivedAt) =>
    l10n.planningLastReceived(DateFormat('dd/MM', 'fr').format(DakarTime.toDakar(receivedAt)), DakarTime.formatTime(receivedAt));
