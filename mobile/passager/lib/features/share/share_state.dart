import '../auth/phone_number.dart';

/// Écran du parcours de partage.
enum ShareStep {
  /// Ce que verra le proche, avant tout envoi ; aussi le partage avec une application.
  choice,

  /// Numéro du proche, envoi et ses échecs.
  number,

  /// `201` avec `smsSent` : « SMS envoyé ».
  sent,

  /// `201` sans `smsSent` : « Le SMS n'est pas parti ».
  notSent,

  /// `409 RIDE_NOT_ACTIVE` : « Partage impossible ».
  inactive,
}

/// Échec de la dernière demande (SMS à l'écran du numéro, lien à l'écran du choix).
enum ShareFailure { error, rateLimited, invalidPhone }

/// État du parcours de partage. Le numéro du proche reste en mémoire : aucun `toString` ne le
/// reprend, il n'est écrit ni sur l'appareil ni dans un journal.
class ShareState {
  const ShareState({
    this.rideId,
    this.step = ShareStep.choice,
    this.phone = '',
    this.sending = false,
    this.preparing = false,
    this.doubt = false,
    this.failure,
    this.offline = false,
  });

  /// Course concernée ; `null` : aucun parcours ouvert.
  final String? rideId;

  final ShareStep step;

  /// Saisie du numéro, telle quelle.
  final String phone;

  final bool sending;

  /// « Préparation du lien… » : le lien à partager avec une application est demandé au cœur.
  final bool preparing;

  /// Une demande est partie sans réponse : le SMS a pu partir. Seul un `201` le lève.
  final bool doubt;

  final ShareFailure? failure;

  final bool offline;

  /// Numéro à la forme du contrat, `null` tant que la saisie n'a pas ses 9 chiffres.
  String? get normalizedPhone => PhoneNumber.normalize(phone);

  /// Le numéro ne se modifie plus (envoi en cours ou doute gardé).
  bool get phoneLocked => sending || doubt;

  /// Seul endroit où se décide si « Envoyer le SMS » (ou « Réessayer ») peut partir. Après un
  /// `429`, le bouton reste actif : aucun délai n'est fixé et le cœur réapplique sa limite.
  bool get canSend =>
      rideId != null &&
      step == ShareStep.number &&
      !sending &&
      !preparing &&
      !offline &&
      failure != ShareFailure.invalidPhone &&
      (doubt || normalizedPhone != null);

  /// « Partager avec une application » : à l'écran du choix (sauf après un `429`, maquette) et
  /// sur « Le SMS n'est pas parti ».
  bool get canShareWithApp =>
      rideId != null &&
      !sending &&
      !preparing &&
      !offline &&
      (step == ShareStep.notSent ||
          (step == ShareStep.choice && failure != ShareFailure.rateLimited));

  ShareState copyWith({
    ShareStep? step,
    String? phone,
    bool? sending,
    bool? preparing,
    bool? doubt,
    ShareFailure? failure,
    bool clearFailure = false,
    bool? offline,
  }) => ShareState(
    rideId: rideId,
    step: step ?? this.step,
    phone: phone ?? this.phone,
    sending: sending ?? this.sending,
    preparing: preparing ?? this.preparing,
    doubt: doubt ?? this.doubt,
    failure: clearFailure ? null : failure ?? this.failure,
    offline: offline ?? this.offline,
  );

  @override
  String toString() => 'ShareState(step: ${step.name}, sending: $sending, preparing: $preparing, doubt: $doubt)';
}
