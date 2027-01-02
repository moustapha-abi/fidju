import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';

import 'location_updates.dart';

/// Lecteur de position qui n'ouvre jamais deux dialogues d'autorisation à la fois.
///
/// Le suivi du service et la course hélée partagent le même lecteur (`main.dart`) et
/// peuvent chacun demander l'autorisation. Le système n'accepte qu'une demande à la fois :
/// la seconde échouerait. Ici, une demande lancée pendant qu'une autre attend reçoit la
/// réponse de la première. Le reste (lecture, état de l'autorisation, réglages) passe tel
/// quel : deux lectures de la position en même temps sont permises.
class SharedAccessLocationReader implements LocationReader, LocationUpdates {
  /// Enveloppe [inner].
  SharedAccessLocationReader(this._inner);

  final LocationReader _inner;
  Future<LocationAccess>? _pendingRequest;

  /// Suivi continu, si le lecteur enveloppé le permet ; sans effet sinon.
  @override
  void startUpdates() {
    if (_inner case final LocationUpdates updates) updates.startUpdates();
  }

  @override
  void stopUpdates() {
    if (_inner case final LocationUpdates updates) updates.stopUpdates();
  }

  @override
  LocationFix? get recentFix => switch (_inner) {
    final LocationUpdates updates => updates.recentFix,
    _ => null,
  };

  @override
  Future<LocationAccess> checkAccess() => _inner.checkAccess();

  @override
  Future<LocationAccess> requestAccess() {
    final Future<LocationAccess>? pending = _pendingRequest;
    if (pending != null) return pending;
    late final Future<LocationAccess> request;
    request = _inner.requestAccess().whenComplete(() {
      if (identical(_pendingRequest, request)) _pendingRequest = null;
    });
    _pendingRequest = request;
    return request;
  }

  @override
  Future<LocationFix> read({required Duration timeLimit}) => _inner.read(timeLimit: timeLimit);

  @override
  Future<bool> openAppSettings() => _inner.openAppSettings();

  @override
  Future<bool> openLocationSettings() => _inner.openLocationSettings();
}
