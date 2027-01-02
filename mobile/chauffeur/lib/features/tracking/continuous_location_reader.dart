import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';

import 'location_updates.dart';

/// Lecteur qui rend la dernière position d'un flux continu, tant que le suivi est demandé.
///
/// Une lecture ponctuelle rallume le GPS et prend la première position reçue : en
/// roulant, elle est souvent ancienne (position figée puis saut, issue #884). Avec un flux
/// continu, le GPS reste actif et chaque lecture prend une position reçue depuis moins de
/// [maxFixAge], ou attend la suivante.
///
/// Le flux s'ouvre à la première lecture qui suit [startUpdates], jamais avant, et se
/// ferme à [stopUpdates]. Sans suivi demandé, chaque lecture est ponctuelle ([_inner]).
/// Une erreur ou un délai dépassé ferme le flux : la lecture suivante le rouvre. Aucune
/// position n'est écrite dans un journal ; une seule est gardée, en mémoire.
class ContinuousLocationReader implements LocationReader, LocationUpdates {
  /// Crée le lecteur. [elapsed] rend un temps qui ne recule jamais (remplaçable en test).
  ContinuousLocationReader({
    required this._inner,
    required this._openUpdates,
    required this._serviceEnabled,
    Duration Function()? elapsed,
    this.maxFixAge = const Duration(seconds: 4),
  }) : _elapsed = elapsed ?? _stopwatchElapsed();

  static Duration Function() _stopwatchElapsed() {
    final Stopwatch watch = Stopwatch()..start();
    return () => watch.elapsed;
  }

  final LocationReader _inner;
  final Stream<LocationFix> Function() _openUpdates;
  final Future<bool> Function() _serviceEnabled;
  final Duration Function() _elapsed;

  /// Âge maximal, depuis sa réception, de la position rendue sans attendre (valeur
  /// technique : deux positions du flux, moins que la plus courte cadence d'envoi).
  final Duration maxFixAge;

  bool _wanted = false;
  StreamSubscription<LocationFix>? _subscription;
  LocationFix? _last;
  Duration _lastAt = Duration.zero;
  Completer<LocationFix>? _waiting;

  @override
  void startUpdates() => _wanted = true;

  @override
  void stopUpdates() {
    _wanted = false;
    _close(const LocationReadException(LocationFailure.unknown));
  }

  /// La dernière position du flux, reçue depuis moins de [maxFixAge] : celle que [read]
  /// rendrait sans attendre. Un flux devenu muet (GPS coupé, signal perdu) ne donne donc
  /// plus rien au-delà de cet âge.
  @override
  LocationFix? get recentFix {
    final LocationFix? last = _last;
    return last != null && _elapsed() - _lastAt <= maxFixAge ? last : null;
  }

  @override
  Future<LocationFix> read({required Duration timeLimit}) async {
    if (!_wanted) return _inner.read(timeLimit: timeLimit);
    if (!await _serviceEnabled()) {
      const LocationReadException failure = LocationReadException(LocationFailure.serviceDisabled);
      _close(failure);
      throw failure;
    }
    // Suivi arrêté pendant l'attente : aucun flux n'est rouvert.
    if (!_wanted) throw const LocationReadException(LocationFailure.unknown);
    _open();
    final LocationFix? recent = recentFix;
    if (recent != null) return recent;
    final Completer<LocationFix> waiting = _waiting ??= Completer<LocationFix>();
    try {
      return await waiting.future.timeout(timeLimit);
    } on TimeoutException {
      const LocationReadException failure = LocationReadException(LocationFailure.timeout);
      // Flux muet : fermé, la prochaine lecture en ouvre un neuf.
      if (identical(_waiting, waiting)) _close(failure);
      throw failure;
    }
  }

  void _open() {
    if (_subscription != null) return;
    _subscription = _openUpdates().listen(
      _onFix,
      onError: (Object error) => _close(
        error is LocationReadException ? error : const LocationReadException(LocationFailure.unknown),
      ),
      onDone: () => _close(const LocationReadException(LocationFailure.unknown)),
    );
  }

  void _onFix(LocationFix fix) {
    _last = fix;
    _lastAt = _elapsed();
    final Completer<LocationFix>? waiting = _waiting;
    _waiting = null;
    waiting?.complete(fix);
  }

  /// Ferme le flux, oublie la position gardée et rend [failure] aux lectures en attente.
  void _close(LocationReadException failure) {
    final StreamSubscription<LocationFix>? subscription = _subscription;
    _subscription = null;
    _last = null;
    final Completer<LocationFix>? waiting = _waiting;
    _waiting = null;
    if (subscription != null) unawaited(_cancel(subscription));
    waiting?.completeError(failure);
  }

  Future<void> _cancel(StreamSubscription<LocationFix> subscription) async {
    try {
      await subscription.cancel();
    } on Object {
      // Flux déjà fermé côté système : rien à faire.
    }
  }

  @override
  Future<LocationAccess> checkAccess() => _inner.checkAccess();

  @override
  Future<LocationAccess> requestAccess() => _inner.requestAccess();

  @override
  Future<bool> openAppSettings() => _inner.openAppSettings();

  @override
  Future<bool> openLocationSettings() => _inner.openLocationSettings();
}
