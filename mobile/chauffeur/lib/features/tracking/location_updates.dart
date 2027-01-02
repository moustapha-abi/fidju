import 'package:fidju_shared/fidju_shared.dart';

/// Suivi continu de la position : l'appareil garde le GPS actif entre deux lectures.
///
/// Séparé de `LocationReader` (socle partagé, lecture ponctuelle seulement) : seul le
/// suivi du chauffeur s'en sert, pendant un service ouvert et au premier plan (issue #884).
abstract interface class LocationUpdates {
  /// Position déjà reçue du suivi continu et encore courante, sinon `null`. Lecture immédiate :
  /// ne réveille pas le GPS, n'ouvre ni flux ni dialogue, n'attend rien.
  LocationFix? get recentFix;

  /// Demande le suivi continu. Sans effet s'il est déjà demandé. N'ouvre aucun dialogue.
  void startUpdates();

  /// Arrête le suivi continu et oublie la dernière position. Sans effet s'il est arrêté.
  void stopUpdates();
}
