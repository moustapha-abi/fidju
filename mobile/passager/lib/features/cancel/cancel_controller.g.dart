// GENERATED CODE - DO NOT MODIFY BY HAND

part of 'cancel_controller.dart';

// **************************************************************************
// RiverpodGenerator
// **************************************************************************

// GENERATED CODE - DO NOT MODIFY BY HAND
// ignore_for_file: type=lint, type=warning
/// Annulation de la demande ou de la course par le passager (L1-RID-04, issue #652,
/// partie 1 ; maquette : proposition 59 du design ; règle : ADR 0084).
///
/// Règles :
/// - l'annulation est offerte avant la prise en charge (`DEMANDEE` à `SUR_PLACE`), jamais
///   en `EN_COURSE` : c'est l'écran de suivi qui décide des portes d'entrée ;
/// - la raison est l'un des cinq libellés à toucher ; ce libellé est le motif envoyé ;
/// - le corps de la demande ne porte que `reason` : jamais de position ;
/// - la demande part en appel direct, jamais en file locale : sans réseau,
///   « Confirmer l'annulation » est inactif et rien n'est gardé ([CancelState.canConfirm]
///   est le seul endroit de cette règle) ;
/// - « annulée » n'est affiché que sur la réponse `200` du cœur ;
/// - **doute gardé** : une demande partie sans réponse laisse « Annulation non confirmée ».
///   La même clé d'idempotence et la même raison servent à chaque renvoi, jusqu'à une
///   relecture RÉUSSIE de la course (« Retour au suivi » avec du réseau), une réponse
///   `200` ou la fin de la course. Un refus reçu au renvoi (`401` surtout) ne lève
///   rien : il ne dit pas que le premier envoi n'est pas parti ;
/// - le doute est propre à une course et au compte connecté : il survit à une session
///   expirée du même compte (le `401` d'un renvoi la termine), pas à une déconnexion
///   volontaire ni à un autre compte ;
/// - la raison est une donnée du passager : elle reste dans cet état, n'est écrite dans
///   aucun journal ni aucune exception, et n'est jamais persistée ; aucune clé,
///   identifiant ni raison ne passe par une route.

@ProviderFor(CancelController)
const cancelControllerProvider = CancelControllerProvider._();

/// Annulation de la demande ou de la course par le passager (L1-RID-04, issue #652,
/// partie 1 ; maquette : proposition 59 du design ; règle : ADR 0084).
///
/// Règles :
/// - l'annulation est offerte avant la prise en charge (`DEMANDEE` à `SUR_PLACE`), jamais
///   en `EN_COURSE` : c'est l'écran de suivi qui décide des portes d'entrée ;
/// - la raison est l'un des cinq libellés à toucher ; ce libellé est le motif envoyé ;
/// - le corps de la demande ne porte que `reason` : jamais de position ;
/// - la demande part en appel direct, jamais en file locale : sans réseau,
///   « Confirmer l'annulation » est inactif et rien n'est gardé ([CancelState.canConfirm]
///   est le seul endroit de cette règle) ;
/// - « annulée » n'est affiché que sur la réponse `200` du cœur ;
/// - **doute gardé** : une demande partie sans réponse laisse « Annulation non confirmée ».
///   La même clé d'idempotence et la même raison servent à chaque renvoi, jusqu'à une
///   relecture RÉUSSIE de la course (« Retour au suivi » avec du réseau), une réponse
///   `200` ou la fin de la course. Un refus reçu au renvoi (`401` surtout) ne lève
///   rien : il ne dit pas que le premier envoi n'est pas parti ;
/// - le doute est propre à une course et au compte connecté : il survit à une session
///   expirée du même compte (le `401` d'un renvoi la termine), pas à une déconnexion
///   volontaire ni à un autre compte ;
/// - la raison est une donnée du passager : elle reste dans cet état, n'est écrite dans
///   aucun journal ni aucune exception, et n'est jamais persistée ; aucune clé,
///   identifiant ni raison ne passe par une route.
final class CancelControllerProvider
    extends $NotifierProvider<CancelController, CancelState> {
  /// Annulation de la demande ou de la course par le passager (L1-RID-04, issue #652,
  /// partie 1 ; maquette : proposition 59 du design ; règle : ADR 0084).
  ///
  /// Règles :
  /// - l'annulation est offerte avant la prise en charge (`DEMANDEE` à `SUR_PLACE`), jamais
  ///   en `EN_COURSE` : c'est l'écran de suivi qui décide des portes d'entrée ;
  /// - la raison est l'un des cinq libellés à toucher ; ce libellé est le motif envoyé ;
  /// - le corps de la demande ne porte que `reason` : jamais de position ;
  /// - la demande part en appel direct, jamais en file locale : sans réseau,
  ///   « Confirmer l'annulation » est inactif et rien n'est gardé ([CancelState.canConfirm]
  ///   est le seul endroit de cette règle) ;
  /// - « annulée » n'est affiché que sur la réponse `200` du cœur ;
  /// - **doute gardé** : une demande partie sans réponse laisse « Annulation non confirmée ».
  ///   La même clé d'idempotence et la même raison servent à chaque renvoi, jusqu'à une
  ///   relecture RÉUSSIE de la course (« Retour au suivi » avec du réseau), une réponse
  ///   `200` ou la fin de la course. Un refus reçu au renvoi (`401` surtout) ne lève
  ///   rien : il ne dit pas que le premier envoi n'est pas parti ;
  /// - le doute est propre à une course et au compte connecté : il survit à une session
  ///   expirée du même compte (le `401` d'un renvoi la termine), pas à une déconnexion
  ///   volontaire ni à un autre compte ;
  /// - la raison est une donnée du passager : elle reste dans cet état, n'est écrite dans
  ///   aucun journal ni aucune exception, et n'est jamais persistée ; aucune clé,
  ///   identifiant ni raison ne passe par une route.
  const CancelControllerProvider._()
    : super(
        from: null,
        argument: null,
        retry: null,
        name: r'cancelControllerProvider',
        isAutoDispose: false,
        dependencies: null,
        $allTransitiveDependencies: null,
      );

  @override
  String debugGetCreateSourceHash() => _$cancelControllerHash();

  @$internal
  @override
  CancelController create() => CancelController();

  /// {@macro riverpod.override_with_value}
  Override overrideWithValue(CancelState value) {
    return $ProviderOverride(
      origin: this,
      providerOverride: $SyncValueProvider<CancelState>(value),
    );
  }
}

String _$cancelControllerHash() => r'6df369b3f6414538cd3d66af1f00efdb2f873612';

/// Annulation de la demande ou de la course par le passager (L1-RID-04, issue #652,
/// partie 1 ; maquette : proposition 59 du design ; règle : ADR 0084).
///
/// Règles :
/// - l'annulation est offerte avant la prise en charge (`DEMANDEE` à `SUR_PLACE`), jamais
///   en `EN_COURSE` : c'est l'écran de suivi qui décide des portes d'entrée ;
/// - la raison est l'un des cinq libellés à toucher ; ce libellé est le motif envoyé ;
/// - le corps de la demande ne porte que `reason` : jamais de position ;
/// - la demande part en appel direct, jamais en file locale : sans réseau,
///   « Confirmer l'annulation » est inactif et rien n'est gardé ([CancelState.canConfirm]
///   est le seul endroit de cette règle) ;
/// - « annulée » n'est affiché que sur la réponse `200` du cœur ;
/// - **doute gardé** : une demande partie sans réponse laisse « Annulation non confirmée ».
///   La même clé d'idempotence et la même raison servent à chaque renvoi, jusqu'à une
///   relecture RÉUSSIE de la course (« Retour au suivi » avec du réseau), une réponse
///   `200` ou la fin de la course. Un refus reçu au renvoi (`401` surtout) ne lève
///   rien : il ne dit pas que le premier envoi n'est pas parti ;
/// - le doute est propre à une course et au compte connecté : il survit à une session
///   expirée du même compte (le `401` d'un renvoi la termine), pas à une déconnexion
///   volontaire ni à un autre compte ;
/// - la raison est une donnée du passager : elle reste dans cet état, n'est écrite dans
///   aucun journal ni aucune exception, et n'est jamais persistée ; aucune clé,
///   identifiant ni raison ne passe par une route.

abstract class _$CancelController extends $Notifier<CancelState> {
  CancelState build();
  @$mustCallSuper
  @override
  void runBuild() {
    final created = build();
    final ref = this.ref as $Ref<CancelState, CancelState>;
    final element =
        ref.element
            as $ClassProviderElement<
              AnyNotifier<CancelState, CancelState>,
              CancelState,
              Object?,
              Object?
            >;
    element.handleValue(ref, created);
  }
}
