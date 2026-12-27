import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'lost_report.dart';
import 'report_gateway.dart';
import 'report_state.dart';

/// Intervalle de relecture de l'état du réseau tant que l'écran de signalement se croit sans
/// réseau : le système peut garder une interface active alors que le cœur ne répond pas, et
/// ne signale alors aucun retour. Remplaçable en test.
final Provider<Duration> reportNetworkPollProvider = Provider<Duration>(
  (Ref ref) => const Duration(seconds: 3),
);

/// Courses dont le chauffeur a déjà fait enregistrer un signalement pendant cette session :
/// la porte d'entrée « Signaler le passager » disparaît pour elles et se change en message
/// (« Signalement enregistré. FIDJU l'a reçu. »).
///
/// Ne garde que des identifiants de course, jamais le texte. En mémoire seulement : vidé à
/// la fin de session et au changement de chauffeur (`ServiceScopeListener`).
class ReportedRides extends Notifier<Set<String>> {
  @override
  Set<String> build() => const <String>{};

  /// Note que [rideId] a un signalement enregistré par le cœur.
  void add(String rideId) {
    if (state.contains(rideId)) return;
    state = <String>{...state, rideId};
  }
}

/// Courses signalées pendant cette session.
final NotifierProvider<ReportedRides, Set<String>> reportedRidesProvider =
    NotifierProvider<ReportedRides, Set<String>>(ReportedRides.new);

/// Signalement d'un passager par le chauffeur, après une course payée ou annulée (L1-SAF-02,
/// partie chauffeur ; maquette : proposition 58 du README du design, issue #635).
///
/// Règles :
/// - le signalement est un texte libre de 1 à 2 000 caractères (`ReportCreate.description`,
///   comptés en points de code comme le cœur) ; un texte fait seulement d'espaces est vide.
///   Le texte envoyé est le texte sans les espaces de bord ;
/// - le corps de la demande ne porte que `rideId` et `description` : ni identité du passager,
///   ni position, ni note ;
/// - la demande part en appel direct, jamais en file locale : sans réseau, « Envoyer » est
///   inactif et rien n'est gardé sur le téléphone ([ReportState.canSend] est le seul endroit
///   de cette règle, décision du product owner titulaire du 15 décembre 2026) ;
/// - « enregistré » n'est affiché que sur la réponse `201` du cœur ;
/// - la clé d'idempotence est générée une fois par essai et gardée tant que le cœur n'a pas
///   répondu définitivement : un renvoi après une coupure ou une panne la réutilise, donc un
///   seul signalement est enregistré. Un texte modifié, ou un refus définitif, est un autre
///   essai (nouvelle clé) ;
/// - le texte est une donnée personnelle possible : il reste en mémoire dans cet état seul,
///   n'est écrit dans aucun journal ni aucune exception, et n'est jamais persisté. Il est
///   vidé à la fermeture de l'écran ([close]) et à la fin de session (`ServiceScopeListener`).
class ReportController extends Notifier<ReportState> {
  String? _key;

  /// Course et texte auxquels appartient la clé gardée.
  String? _keyedRideId;
  String? _keyedText;

  StreamSubscription<bool>? _network;
  Timer? _poll;

  /// Avance à chaque `build()` et à chaque fermeture : une réponse partie avant est ignorée.
  int _generation = 0;

  @override
  ReportState build() {
    // La passerelle est lue à l'envoi (`ref.read`), jamais observée ici : un changement du
    // fournisseur ne doit pas reconstruire le contrôleur ni vider la saisie.
    ref.onDispose(_stopNetwork);
    // `invalidate` relance `build()` sur la MÊME instance : les champs privés survivent,
    // donc la clé et le texte gardés d'un chauffeur ne doivent pas servir au suivant.
    _generation++;
    _stopNetwork();
    _forgetKey();
    return const ReportState();
  }

  ReportGateway get _gateway => ref.read(reportGatewayProvider);

  /// Ouvre le signalement de la course [rideId], texte vide.
  void open({required String rideId, required ReportOrigin origin, String? pickupLabel}) {
    _generation++;
    _forgetKey();
    state = ReportState(rideId: rideId, origin: origin, pickupLabel: pickupLabel);
    _stopNetwork();
    try {
      _network = ref.read(networkStatusProvider).onlineChanges.listen(
        (bool online) => _setOnline(online),
        // Un état du réseau illisible ne bloque pas le chauffeur.
        onError: (Object _) {},
      );
    } on Object {
      _network = null;
    }
    unawaited(_syncNetwork());
  }

  /// Numéro du parcours en cours : l'écran le garde à son ouverture pour ne vider, à sa
  /// fermeture, que son propre parcours.
  int get session => _generation;

  /// Ferme le parcours sans rien envoyer : texte, clé et abonnements sont libérés. Avec
  /// [session], sans effet si un autre parcours s'est ouvert depuis.
  void close({int? session}) {
    if (!ref.mounted || (session != null && session != _generation)) return;
    _generation++;
    _stopNetwork();
    _forgetKey();
    state = const ReportState();
  }

  void _stopNetwork() {
    unawaited(_network?.cancel());
    _network = null;
    _poll?.cancel();
    _poll = null;
  }

  Future<void> _syncNetwork() async {
    bool online;
    try {
      online = await ref.read(networkStatusProvider).isOnline;
    } on Object {
      online = true;
    }
    if (!ref.mounted) return;
    _setOnline(online);
  }

  void _setOnline(bool online) {
    if (!ref.mounted || state.rideId == null || state.online == online) return;
    // Pendant l'envoi et une fois l'issue connue, l'état du réseau ne change rien.
    if (state.phase != ReportPhase.editing) return;
    state = state.copyWith(online: online);
    _poll?.cancel();
    _poll = null;
    if (!online) {
      _poll = Timer.periodic(
        ref.read(reportNetworkPollProvider),
        (Timer _) => unawaited(_syncNetwork()),
      );
    }
  }

  /// Le texte change (saisie du chauffeur). Sans effet pendant l'envoi ni hors saisie. Un
  /// texte trop long est coupé à 2 000 caractères, le caractère nul est retiré.
  void setText(String text) {
    if (state.rideId == null || state.phase != ReportPhase.editing || state.textLocked) return;
    state = state.copyWith(text: clampReportText(text), clearFailure: true);
  }

  /// « Envoyer le signalement ». Sans effet si le texte est vide, sans réseau, ou si un
  /// envoi est en cours ([ReportState.canSend]).
  Future<void> send() async {
    if (!state.canSend) return;
    final String rideId = state.rideId!;
    final String text = state.trimmedText;
    if (_key == null || _keyedRideId != rideId || _keyedText != text) {
      _key = IdempotencyKey.generate();
      _keyedRideId = rideId;
      _keyedText = text;
    }
    final String key = _key!;
    final int generation = _generation;
    // Renvoi d'un envoi non confirmé : le premier envoi a pu être enregistré par le cœur.
    final bool unconfirmed = state.textLocked;
    // Posé avant tout `await` : un second toucher pendant l'envoi est ignoré.
    state = state.copyWith(phase: ReportPhase.sending, clearFailure: true);
    final ReportResult result;
    try {
      result = await _gateway.report(rideId, description: text, idempotencyKey: key);
    } on Object {
      if (!_current(generation, rideId)) return;
      // Erreur interne : le signalement a pu partir, la clé est gardée, rien n'est affirmé.
      ref.read(lostReportProvider.notifier).retakeUnconfirmed(rideId);
      state = state.copyWith(
        phase: ReportPhase.editing,
        failure: ReportFailure.unexpected,
        textLocked: true,
      );
      return;
    }
    if (!_current(generation, rideId)) return;
    switch (result) {
      case ReportSaved():
        _forgetKey();
        ref.read(reportedRidesProvider.notifier).add(rideId);
        ref.read(lostReportProvider.notifier).retakeSaved(rideId);
        state = state.copyWith(text: '', phase: ReportPhase.done, clearFailure: true);
      case ReportDeclined(:final ReportDecline decline, :final String? traceId):
        // Refus du cœur : la clé de cet essai est épuisée. Sur 409 et 404 du renvoi, le cœur a
        // d'abord rejoué un `201` mémorisé : « rien n'est parti » reste vrai. Sur 403, il ne
        // le dit pas : après un envoi non confirmé, le refus l'écrit « non confirmé ».
        _forgetKey();
        ref.read(lostReportProvider.notifier).retakeDeclined(rideId);
        state = state.copyWith(
          text: '',
          phase: ReportPhase.declined,
          decline: decline,
          traceId: traceId,
          textLocked: false,
          declineUnconfirmed: unconfirmed && decline == ReportDecline.forbidden,
        );
      case ReportRefused(:final ReportFailure failure, :final String? traceId):
        if (unconfirmed) {
          // Le premier envoi a pu être enregistré : ni la clé, ni le texte, ni le verrou ne
          // sont lâchés (après une reconnexion, le renvoi repart sous la même clé). Un refus
          // sans code connu est dit « non confirmé ».
          state = state.copyWith(
            phase: ReportPhase.editing,
            failure: failure == ReportFailure.refused ? ReportFailure.refusedUnconfirmed : failure,
            traceId: traceId,
            textLocked: true,
          );
          return;
        }
        // Refus définitif : la clé de cet essai est épuisée, le texte se débloque.
        _forgetKey();
        state = state.copyWith(
          phase: ReportPhase.editing,
          failure: failure,
          traceId: traceId,
          textLocked: false,
        );
      case ReportRetry(:final bool offline, :final ReportFailure? failure, :final String? traceId):
        // La clé est gardée : un nouveau toucher sur le même texte la réutilise.
        ref.read(lostReportProvider.notifier).retakeUnconfirmed(rideId);
        state = state.copyWith(phase: ReportPhase.editing, textLocked: true);
        if (offline) {
          _setOnline(false);
        } else {
          state = state.copyWith(failure: failure ?? ReportFailure.serverBusy, traceId: traceId);
        }
    }
  }

  bool _current(int generation, String rideId) =>
      ref.mounted && generation == _generation && state.rideId == rideId;

  void _forgetKey() {
    _key = null;
    _keyedRideId = null;
    _keyedText = null;
  }
}

/// État du parcours de signalement.
final NotifierProvider<ReportController, ReportState> reportControllerProvider =
    NotifierProvider<ReportController, ReportState>(ReportController.new);
