import 'dart:async';
import 'dart:ui' show Rect;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:riverpod_annotation/riverpod_annotation.dart';

import 'share_gateway.dart';
import 'share_sheet.dart';
import 'share_state.dart';

part 'share_controller.g.dart';

/// Partage du trajet par lien, par SMS ou avec une application (L1-RID-04, issue #822 ;
/// maquette : proposition 75 du design ; contrat : `createRideShareLink`).
///
/// Règles :
/// - la demande part en appel direct, jamais en file locale : sans réseau, « Envoyer » est
///   inactif, rien n'est gardé sur l'appareil ni renvoyé au retour du réseau ;
/// - une clé d'idempotence par essai, réutilisée telle quelle tant que le numéro est le même et
///   que le cœur n'a pas répondu définitivement ;
/// - **doute gardé** : une demande partie sans réponse verrouille le numéro. Le même numéro et la
///   même clé servent au réessai, aussi après un retour au suivi, jusqu'à un `201` ; un réessai
///   en échec ne lève rien ;
/// - le numéro du proche et la clé restent en mémoire : oubliés à la sortie de l'écran (sauf
///   doute), à la déconnexion et au changement de compte ;
/// - **course finie pour le partage** (hors de `ACCEPTEE` à `EN_COURSE`, ou
///   `409 RIDE_NOT_ACTIVE`) : tout est oublié, doute compris. Tout de suite si l'écran est
///   fermé, sinon à sa fermeture, et au plus tard à « Retour à l'accueil » ([clear]) ;
/// - **partage avec une application** ([shareWithApp]) : le lien n'est créé qu'au toucher, sans
///   numéro, avec sa propre clé, gardée tant que la feuille de partage ne s'est pas ouverte.
///   L'app ne sait pas si le message est parti et ne l'affirme pas ; un doute sur un SMS reste.
@Riverpod(keepAlive: true)
class ShareController extends _$ShareController {
  /// Clé de l'essai sans réponse définitive, et numéro avec lequel elle est partie.
  String? _key;
  String? _keyPhone;

  /// Clé de la demande de lien à partager avec une application, gardée jusqu'à l'ouverture de
  /// la feuille de partage.
  String? _linkKey;

  /// Lien créé dont le SMS n'est pas parti (écran « Le SMS n'est pas parti »), en mémoire.
  String? _unsentUrl;

  /// Avance à chaque ouverture, fermeture et purge : un lien arrivé après n'est pas partagé.
  int _visit = 0;

  /// Compte connecté connu : un autre compte vide tout.
  String? _userId;

  /// Vrai de l'ouverture de l'écran à sa fermeture ([open], [leave]).
  bool _active = false;

  /// La course n'est plus partageable : plus rien n'est gardé après la fermeture de l'écran.
  bool _rideOver = false;

  StreamSubscription<bool>? _network;

  /// Avance à chaque `build()` et à chaque purge : une réponse partie avant est ignorée.
  int _generation = 0;

  @override
  ShareState build() {
    ref.onDispose(() => unawaited(_network?.cancel()));
    _generation++;
    _forgetLink();
    _key = null;
    _keyPhone = null;
    _active = false;
    _rideOver = false;
    _network = null;
    ref.listen(sessionControllerProvider, (
      AsyncValue<SessionState>? previous,
      AsyncValue<SessionState> next,
    ) {
      final SessionState? session = next.value;
      if (session != null) _onSession(session);
    });
    final SessionState? current = ref.read(sessionControllerProvider).value;
    _userId = current is SessionSignedIn ? current.userId : null;
    return const ShareState();
  }

  /// Autre compte ou déconnexion volontaire : rien de l'ancien compte ne reste. Une session
  /// expirée du même compte garde le doute (et sa clé).
  void _onSession(SessionState session) {
    if (session is SessionSignedIn) {
      final bool switched = _userId != null && _userId != session.userId;
      _userId = session.userId;
      if (switched) _purge();
      return;
    }
    if (session is SessionExpired) return;
    _userId = null;
    _purge();
  }

  /// L'écoute de la session est en pause quand personne n'écoute ce contrôleur : relire le
  /// compte à l'ouverture et avant chaque envoi.
  void _syncAccount() {
    final SessionState? session = ref.read(sessionControllerProvider).value;
    if (session != null) _onSession(session);
  }

  void _forgetLink() {
    _visit++;
    _linkKey = null;
    _unsentUrl = null;
  }

  void _purge() {
    _generation++;
    _forgetLink();
    _key = null;
    _keyPhone = null;
    _active = false;
    _rideOver = false;
    unawaited(_network?.cancel());
    _network = null;
    state = const ShareState();
  }

  /// « Retour à l'accueil » : plus rien du partage n'est gardé.
  void clear() => _purge();

  /// Le suivi a appliqué un état de la course [rideId] ; [shareable] est faux hors de
  /// `ACCEPTEE` à `EN_COURSE`. Écran ouvert : il garde ce qu'il dit jusqu'à sa fermeture.
  void onRide(String rideId, {required bool shareable}) {
    if (state.rideId == null || (state.rideId == rideId && shareable)) return;
    if (_active) {
      _rideOver = true;
    } else {
      _purge();
    }
  }

  /// L'écran de partage est ouvert ([open] sans [leave] depuis).
  bool get isOpen => _active;

  /// Ouvre le partage de la course [rideId]. Un doute gardé pour la MÊME course est repris.
  void open(String rideId) {
    _syncAccount();
    _forgetLink();
    _active = true;
    _rideOver = false;
    if (state.rideId == rideId && state.sending) {
      state = state.copyWith(step: ShareStep.number);
    } else if (state.rideId == rideId && state.doubt) {
      state = ShareState(rideId: rideId, phone: state.phone, doubt: true);
    } else {
      _key = null;
      _keyPhone = null;
      state = ShareState(rideId: rideId);
    }
    unawaited(_network?.cancel());
    _network = null;
    try {
      _network = ref
          .read(networkStatusProvider)
          .onlineChanges
          .listen((bool online) => _setOffline(!online), onError: (Object _) {});
    } on Object {
      // Flux illisible : on ne bloque pas le passager.
    }
    unawaited(_syncNetwork());
  }

  /// L'écran est fermé. Course finie, ou sans doute ni envoi en cours : le numéro et la clé
  /// sont oubliés.
  /// Appelé par le `dispose` de l'écran : l'état change après l'image en cours.
  void leave() {
    _active = false;
    _forgetLink();
    unawaited(_network?.cancel());
    _network = null;
    scheduleMicrotask(() {
      if (!ref.mounted || _active) return;
      if (!_rideOver && (state.sending || state.doubt)) return;
      _purge();
    });
  }

  /// « Envoyer par SMS ».
  void showNumber() {
    if (state.rideId == null || state.preparing) return;
    state = state.copyWith(step: ShareStep.number, clearFailure: true);
  }

  /// « Retour » depuis la saisie du numéro. Sans effet pendant l'envoi.
  void showChoice() {
    if (state.rideId == null || state.sending) return;
    state = state.copyWith(
      step: ShareStep.choice,
      phone: state.doubt ? state.phone : '',
      clearFailure: true,
    );
  }

  /// Saisie du numéro : efface le message du dernier essai.
  void setPhone(String phone) {
    if (state.phoneLocked || phone == state.phone) return;
    state = state.copyWith(phone: phone, clearFailure: true);
  }

  /// Validation au clavier d'un numéro incomplet : « Ce numéro n'est pas valable ».
  void checkPhone() {
    if (state.phoneLocked || state.normalizedPhone != null) return;
    state = state.copyWith(failure: ShareFailure.invalidPhone);
  }

  Future<void> _syncNetwork() async {
    bool online;
    try {
      online = await ref.read(networkStatusProvider).isOnline;
    } on Object {
      online = true;
    }
    if (ref.mounted) _setOffline(!online);
  }

  void _setOffline(bool offline) {
    if (!ref.mounted || !_active || state.offline == offline) return;
    state = state.copyWith(offline: offline);
  }

  /// « Envoyer le SMS » ou « Réessayer ». Sans effet quand [ShareState.canSend] est faux.
  Future<void> send() async {
    _syncAccount();
    if (!state.canSend) return;
    final String rideId = state.rideId!;
    final String phone = state.doubt ? _keyPhone! : state.normalizedPhone!;
    final String key = _keyPhone == phone && _key != null ? _key! : IdempotencyKey.generate();
    _key = key;
    _keyPhone = phone;
    final int generation = _generation;
    // Posé avant tout `await` : un second toucher pendant l'envoi est ignoré.
    state = state.copyWith(sending: true);
    ShareResult result;
    try {
      result = await ref
          .read(shareGatewayProvider)
          .sendBySms(rideId, recipientPhone: phone, idempotencyKey: key);
    } on SessionChanged {
      result = const ShareRefused();
    } on Object {
      // Erreur interne : la demande a pu partir, rien n'est affirmé, la clé est gardée.
      result = const ShareUnconfirmed();
    }
    if (!ref.mounted || generation != _generation || state.rideId != rideId) return;
    final bool doubt = state.doubt;
    switch (result) {
      // Ni SMS parti ni lien à partager (rejeu d'un lien échu) : l'envoi a échoué, et la clé
      // est épuisée.
      case ShareCreated(smsSent: false, url: null):
        _key = null;
        state = state.copyWith(sending: false, doubt: false, failure: ShareFailure.error);
      case ShareCreated(:final bool smsSent, :final String? url):
        _key = null;
        _unsentUrl = smsSent ? null : url;
        state = state.copyWith(
          step: smsSent ? ShareStep.sent : ShareStep.notSent,
          sending: false,
          doubt: false,
          clearFailure: true,
        );
      case ShareUnconfirmed():
        state = state.copyWith(sending: false, doubt: true, clearFailure: true);
      case ShareRideNotActive():
        // Le cœur le dit : la course est finie pour le partage, même si le suivi l'ignore.
        _rideOver = true;
        if (!doubt) _key = null;
        state = state.copyWith(step: ShareStep.inactive, sending: false, clearFailure: true);
      case ShareRateLimited():
        state = state.copyWith(sending: false, failure: ShareFailure.rateLimited);
      case ShareServerError():
        state = state.copyWith(sending: false, failure: ShareFailure.error);
      case ShareInvalidPhone():
        if (!doubt) _key = null;
        state = state.copyWith(
          sending: false,
          failure: doubt ? ShareFailure.error : ShareFailure.invalidPhone,
        );
      case ShareRefused():
        if (!doubt) _key = null;
        state = state.copyWith(sending: false, failure: ShareFailure.error);
    }
  }

  /// « Partager avec une application » : depuis le choix, demande un lien au cœur puis ouvre la
  /// feuille de partage ; depuis « Le SMS n'est pas parti », partage le lien déjà créé. Le texte
  /// partagé vient de [message] (traductions) ; [origin] ancre la feuille sur tablette iOS.
  /// Sans effet quand [ShareState.canShareWithApp] est faux.
  Future<void> shareWithApp({required String Function(String url) message, Rect? origin}) async {
    _syncAccount();
    if (!state.canShareWithApp) return;
    if (state.step == ShareStep.notSent) {
      final String? url = _unsentUrl;
      if (url != null) await _openSheet(message(url), origin);
      return;
    }
    final String rideId = state.rideId!;
    final String key = _linkKey ?? IdempotencyKey.generate();
    _linkKey = key;
    final int visit = _visit;
    // Posé avant tout `await` : un second toucher pendant la demande est ignoré.
    state = state.copyWith(preparing: true, clearFailure: true);
    ShareResult result;
    try {
      result = await ref.read(shareGatewayProvider).createLink(rideId, idempotencyKey: key);
    } on SessionChanged {
      result = const ShareRefused();
    } on Object {
      result = const ShareUnconfirmed();
    }
    if (!ref.mounted) return;
    _syncAccount();
    if (visit != _visit || state.rideId != rideId) return;
    switch (result) {
      // Pas d'adresse à partager (rejeu d'un lien échu) : la clé est épuisée.
      case ShareCreated(url: null):
        _linkKey = null;
        state = state.copyWith(preparing: false, failure: ShareFailure.error);
      case ShareCreated(:final String? url):
        _linkKey = null;
        state = state.copyWith(preparing: false);
        // Feuille non ouverte : la même clé rendra le même lien au prochain toucher.
        if (!await _openSheet(message(url!), origin) && visit == _visit) _linkKey = key;
      case ShareRideNotActive():
        _rideOver = true;
        _linkKey = null;
        state = state.copyWith(step: ShareStep.inactive, preparing: false);
      case ShareRateLimited():
        state = state.copyWith(preparing: false, failure: ShareFailure.rateLimited);
      // Réponse perdue ou panne : rien n'est parti vers le proche ; même clé au réessai.
      case ShareUnconfirmed() || ShareServerError():
        state = state.copyWith(preparing: false, failure: ShareFailure.error);
      case ShareInvalidPhone() || ShareRefused():
        _linkKey = null;
        state = state.copyWith(preparing: false, failure: ShareFailure.error);
    }
  }

  /// Faux si la feuille de partage n'a pas pu s'ouvrir. La maquette ne décrit pas ce cas :
  /// rien n'est affiché, rien n'est journalisé (l'erreur pourrait citer le lien).
  Future<bool> _openSheet(String text, Rect? origin) async {
    try {
      await ref.read(shareSheetProvider).shareText(text, origin: origin);
      return true;
    } on Object {
      return false;
    }
  }
}
