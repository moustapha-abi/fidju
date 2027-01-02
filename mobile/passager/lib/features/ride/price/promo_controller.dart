import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../destination/destination_providers.dart';
import '../destination/landmark.dart';
import '../order/order_controller.dart' show estimateKeyGeneratorProvider, orderPriceApiProvider;
import 'price_estimate.dart';
import 'price_providers.dart';

/// Longueur maximale d'un code (contrat, `PriceEstimateRequest.promoCode`).
const int promoCodeMaxLength = 30;

/// Ce que l'écran dit d'un code qui n'est pas appliqué.
enum PromoNotice {
  /// « Appliquer » touché sans code.
  empty,

  /// Aucune session : le code demande un compte (ADR 0063, décision 9).
  visitor,

  /// Inconnu, inactif ou hors période.
  invalid,

  /// Nombre total d'usages atteint.
  exhausted,

  /// Usages permis à ce passager atteints.
  passengerLimit,

  /// Trop de codes refusés : le cœur ne vérifie plus de code pour le moment.
  tooManyAttempts,

  /// Aucun réseau.
  offline,

  /// Trop de demandes.
  rateLimited,

  /// Compte désactivé.
  accountDisabled,

  /// Pas de réponse exploitable : rien n'est affirmé sur le code.
  unverified,
}

/// Saisie et vérification du code promotionnel, en mémoire seulement.
class PromoState {
  /// Crée un état ; sans argument, seule la ligne « Ajouter un code promo ».
  const PromoState({
    this.open = false,
    this.input = '',
    this.verifying = false,
    this.notice,
    this.retryAfter,
    this.applied,
    this.owner,
    this.afterLogin = false,
  });

  /// Le champ de saisie est ouvert.
  final bool open;

  /// Code saisi.
  final String input;

  /// Vérification en cours.
  final bool verifying;

  /// Pourquoi le code n'est pas appliqué.
  final PromoNotice? notice;

  /// Délai donné par le cœur avant un nouvel essai ([PromoNotice.tooManyAttempts]),
  /// s'il est connu.
  final Duration? retryAfter;

  /// Estimation qui porte le code accepté ; `null` : aucune réduction.
  final PriceEstimate? applied;

  /// Compte pour lequel le code a été accepté (les usages sont propres au passager).
  final String? owner;

  /// Le code vient d'être vérifié au retour de la connexion.
  final bool afterLogin;

  /// Le code gardé à l'écran attend la connexion.
  bool get awaitingLogin => notice == PromoNotice.visitor;

  /// Un code est saisi mais pas vérifié : un visiteur doit se connecter avant de
  /// commander, le montant pouvant changer.
  bool get holdsCodeForLogin => open && applied == null && input.trim().isNotEmpty;

  /// Code à envoyer avec la commande du compte [userId] (`null` : session à
  /// rouvrir, le code est gardé). Jamais le code accepté pour un autre compte.
  String? codeFor(String? userId) {
    final PriceEstimate? estimate = applied;
    if (estimate == null || (userId != null && userId != owner)) return null;
    return estimate.promoCode;
  }
}

/// Vérifie le code auprès du cœur par `createPriceEstimate` avec le jeton. Une
/// réduction n'est affichée qu'après une réponse qui la porte.
class PromoController extends Notifier<PromoState> {
  /// Vérification attendue : une réponse d'une vérification abandonnée est ignorée.
  Object? _run;

  /// Demande sans réponse définitive, sa clé et son compte : la clé n'est reprise
  /// au nouvel essai que pour ce même compte.
  PriceRequest? _pending;
  String? _pendingKey;
  String? _pendingUser;

  @override
  PromoState build() {
    // Changer de destination repart sans code (maquette, proposition 74).
    ref.watch(destinationSelectionProvider.select((DestinationSelection? d) => d?.id));
    _run = null;
    return const PromoState();
  }

  /// Ouvre le champ de saisie.
  void open() => state = const PromoState(open: true);

  /// Retient la saisie. Le message précédent ne la concerne plus, sauf
  /// l'invitation à se connecter.
  void type(String value) {
    if (state.verifying) return;
    state = PromoState(
      open: true,
      input: value,
      notice: state.awaitingLogin ? PromoNotice.visitor : null,
    );
  }

  /// Le code saisi attend la connexion.
  void waitForLogin() =>
      state = PromoState(open: true, input: state.input, notice: PromoNotice.visitor);

  /// Retire le code et toute réduction.
  void reset() {
    _run = null;
    _forgetPending();
    state = const PromoState();
  }

  void _forgetPending() {
    _pending = null;
    _pendingKey = null;
    _pendingUser = null;
  }

  /// Oublie la demande en attente si [session] est celle d'un autre compte.
  void _forgetPendingOfAnotherAccount(SessionState? session) {
    if (session is SessionSignedIn && _pendingUser != null && session.userId != _pendingUser) {
      _forgetPending();
    }
  }

  /// Le prix a changé depuis la vérification : montre les montants à jour.
  void updateApplied(PriceEstimate estimate) {
    if (state.applied == null) return;
    state = PromoState(input: state.input, applied: estimate, owner: state.owner);
  }

  /// La session a changé : vérifie le code qui attendait la connexion, ou retire
  /// la réduction d'un autre compte.
  Future<void> onSession() async {
    final SessionState? session = ref.read(sessionControllerProvider).value;
    _forgetPendingOfAnotherAccount(session);
    if (state.awaitingLogin) {
      if (session is! SessionSignedIn) return;
      if (state.input.trim().isEmpty) {
        state = const PromoState(open: true);
        return;
      }
      await apply(afterLogin: true);
    } else if (state.owner != null &&
        (session is SessionSignedOut ||
            (session is SessionSignedIn && session.userId != state.owner))) {
      reset();
    }
  }

  /// Vérifie le code saisi. Sans session, rien n'est envoyé au cœur.
  Future<void> apply({bool afterLogin = false}) async {
    if (state.verifying) return;
    final String code = state.input.trim().toUpperCase();
    if (code.isEmpty) {
      _refuse(code, PromoNotice.empty);
      return;
    }
    if (code.length > promoCodeMaxLength) {
      _refuse(code, PromoNotice.invalid);
      return;
    }
    final PriceRequest? trip = ref.read(priceRequestProvider);
    if (trip == null) return;
    final Object run = Object();
    _run = run;
    state = PromoState(open: true, input: code, verifying: true);
    try {
      final SessionState session =
          ref.read(sessionControllerProvider).value ??
          await ref.read(sessionControllerProvider.future);
      if (!identical(_run, run)) return;
      if (session is! SessionSignedIn) {
        _refuse(code, PromoNotice.visitor);
        return;
      }
      final PriceRequest request = PriceRequest(
        pickup: trip.pickup,
        dropoff: trip.dropoff,
        promoCode: code,
      );
      // L'écran ne suit pas la session tant qu'aucun code n'est appliqué : le
      // compte est revérifié ici avant de reprendre une clé.
      _forgetPendingOfAnotherAccount(session);
      final String? known = request == _pending ? _pendingKey : null;
      final String key = known ?? ref.read(estimateKeyGeneratorProvider)();
      _pending = request;
      _pendingKey = key;
      _pendingUser = session.userId;
      final PriceEstimate estimate = await ref
          .read(orderPriceApiProvider)
          .estimate(request, authenticated: true, idempotencyKey: key);
      if (!identical(_run, run)) return;
      _forgetPending();
      // Sans réduction, ou avec une course gratuite (refusée par le contrat) :
      // réponse inexploitable, aucun montant n'en est tiré.
      if (estimate.promoCode == null || estimate.discountXof <= 0 || estimate.amountDueXof < 1) {
        _refuse(code, PromoNotice.unverified);
        return;
      }
      state = PromoState(
        input: code,
        applied: estimate,
        owner: session.userId,
        afterLogin: afterLogin,
      );
    } on PriceFailure catch (failure) {
      if (!identical(_run, run)) return;
      final PromoNotice notice = switch (failure.kind) {
        PriceFailureKind.promoInvalid => PromoNotice.invalid,
        PriceFailureKind.promoExhausted => PromoNotice.exhausted,
        PriceFailureKind.promoPassengerLimit => PromoNotice.passengerLimit,
        PriceFailureKind.promoTooManyAttempts => PromoNotice.tooManyAttempts,
        PriceFailureKind.offline => PromoNotice.offline,
        PriceFailureKind.rateLimited => PromoNotice.rateLimited,
        PriceFailureKind.accountDisabled => PromoNotice.accountDisabled,
        PriceFailureKind.unauthorized => _noSessionOr(PromoNotice.unverified),
        PriceFailureKind.outsideZone || PriceFailureKind.failed => PromoNotice.unverified,
      };
      // Refus du code : réponse définitive, la clé ne resservira pas.
      if (notice == PromoNotice.invalid ||
          notice == PromoNotice.exhausted ||
          notice == PromoNotice.passengerLimit) {
        _forgetPending();
      }
      _refuse(code, notice, retryAfter: failure.retryAfter);
    } on Object {
      // Cause imprévue (session changée pendant l'appel) : le champ reste utilisable.
      if (!identical(_run, run)) return;
      _refuse(code, _noSessionOr(PromoNotice.unverified));
    }
  }

  /// Invitation à se connecter si la session est fermée, sinon [notice] : jamais
  /// de nouvelle vérification automatique avec une session encore ouverte.
  PromoNotice _noSessionOr(PromoNotice notice) =>
      ref.read(sessionControllerProvider).value is SessionSignedIn ? notice : PromoNotice.visitor;

  void _refuse(String code, PromoNotice notice, {Duration? retryAfter}) =>
      state = PromoState(open: true, input: code, notice: notice, retryAfter: retryAfter);
}

/// Code promotionnel de la commande en préparation.
final NotifierProvider<PromoController, PromoState> promoProvider =
    NotifierProvider<PromoController, PromoState>(PromoController.new);
