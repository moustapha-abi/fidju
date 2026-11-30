import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/api_providers.dart';
import 'passenger_auth_api.dart';
import 'phone_number.dart';

final Provider<PassengerAuthApi> passengerAuthApiProvider = Provider<PassengerAuthApi>(
  (Ref ref) => PassengerAuthApi(ref.watch(apiClientProvider)),
);

enum LoginStep { phone, code }

/// Erreur de connexion à afficher en clair (jamais le code technique du serveur).
enum LoginError {
  /// Numéro invalide (contrôle local ou `422`).
  invalidPhone,

  /// `OTP_INVALID` : code incorrect, saisie à refaire.
  otpInvalid,

  /// `OTP_EXPIRED` : demander un nouveau code.
  otpExpired,

  /// `OTP_LOCKED` : numéro bloqué, saisie bloquée jusqu'à [LoginState.blockedUntil].
  otpLocked,

  /// `RATE_LIMITED` : trop de demandes.
  rateLimited,

  /// `OTP_RESEND_TOO_SOON` : un code vient d'être envoyé.
  resendTooSoon,

  /// `ACCOUNT_DISABLED`.
  accountDisabled,

  /// Fournisseur SMS ou serveur en erreur : ne dit rien du numéro, la demande peut être refaite.
  serviceUnavailable,

  /// Aucun réseau : rien n'est mis en file.
  offline,

  /// La session n'a pas pu être ouverte sur ce téléphone.
  sessionFailed,

  /// Toute autre erreur.
  generic,
}

/// État de la connexion. Le numéro et le code ne vivent qu'en mémoire, le temps
/// de l'écran : ni journal, ni base locale, ni préférences.
class LoginState {
  const LoginState({
    this.step = LoginStep.phone,
    this.phoneNumber,
    this.otpRequestId,
    this.expiresAt,
    this.resendAvailableAt,
    this.busy = false,
    this.error,
    this.retryAfter,
    this.blockedUntil,
    this.codeResets = 0,
    this.signedIn = false,
  });

  final LoginStep step;

  /// Numéro normalisé (`+221…`), une fois le code demandé.
  final String? phoneNumber;
  final String? otpRequestId;
  final DateTime? expiresAt;
  final DateTime? resendAvailableAt;
  final bool busy;
  final LoginError? error;

  /// Délai de `Retry-After` de l'erreur courante, s'il est connu.
  final Duration? retryAfter;

  /// Fin du blocage (numéro bloqué ou limite atteinte), s'il y en a un.
  final DateTime? blockedUntil;

  /// Incrémenté pour demander à l'écran d'effacer le champ du code.
  final int codeResets;

  /// Vrai quand la session est ouverte : l'écran passe à la route de retour.
  final bool signedIn;

  LoginState copyWith({
    LoginStep? step,
    String? Function()? phoneNumber,
    String? Function()? otpRequestId,
    DateTime? Function()? expiresAt,
    DateTime? Function()? resendAvailableAt,
    bool? busy,
    LoginError? Function()? error,
    Duration? Function()? retryAfter,
    DateTime? Function()? blockedUntil,
    int? codeResets,
    bool? signedIn,
  }) => LoginState(
    step: step ?? this.step,
    phoneNumber: phoneNumber != null ? phoneNumber() : this.phoneNumber,
    otpRequestId: otpRequestId != null ? otpRequestId() : this.otpRequestId,
    expiresAt: expiresAt != null ? expiresAt() : this.expiresAt,
    resendAvailableAt: resendAvailableAt != null ? resendAvailableAt() : this.resendAvailableAt,
    busy: busy ?? this.busy,
    error: error != null ? error() : this.error,
    retryAfter: retryAfter != null ? retryAfter() : this.retryAfter,
    blockedUntil: blockedUntil != null ? blockedUntil() : this.blockedUntil,
    codeResets: codeResets ?? this.codeResets,
    signedIn: signedIn ?? this.signedIn,
  );

  /// Ne reprend ni le numéro, ni le code.
  @override
  String toString() => 'LoginState(step: ${step.name}, busy: $busy, error: ${error?.name})';
}

/// Détruit avec l'écran de connexion : le numéro et la demande en cours ne
/// survivent pas à sa fermeture.
final NotifierProvider<LoginController, LoginState> loginControllerProvider =
    NotifierProvider.autoDispose<LoginController, LoginState>(LoginController.new);

/// Connexion du passager : numéro, demande du code, saisie du code, ouverture de
/// la session. Rien ne passe par la file locale (ADR 0014, point 4).
class LoginController extends Notifier<LoginState> {
  static final RegExp _codePattern = RegExp(r'^[0-9]{4,8}$');

  /// Clé d'idempotence de la demande de code en cours, gardée en mémoire le temps
  /// des renvois de la même demande (après une erreur), jamais écrite.
  String? _requestKey;
  String? _requestPhone;

  /// Numéro de la tentative en cours : « Changer de numéro » le fait avancer, et la
  /// réponse d'une tentative abandonnée est alors écartée.
  int _attempt = 0;

  DateTime _now() => ref.read(sessionClockProvider)();

  @override
  LoginState build() => const LoginState();

  /// Demande un code pour la saisie [raw]. Un numéro invalide est refusé sans appel.
  Future<void> submitPhone(String raw) async {
    if (state.busy) return;
    final String? phone = PhoneNumber.normalize(raw);
    if (phone == null) {
      state = state.copyWith(error: () => LoginError.invalidPhone, retryAfter: () => null);
      return;
    }
    await _requestCode(phone);
  }

  /// Redemande un code pour le même numéro (après l'heure de renvoi, ou si le code a expiré).
  Future<void> resend() async {
    final String? phone = state.phoneNumber;
    if (state.busy || phone == null) return;
    await _requestCode(phone);
  }

  /// Revient à la saisie du numéro : la demande en cours est abandonnée.
  void changeNumber() {
    _attempt++;
    _requestKey = null;
    _requestPhone = null;
    state = const LoginState();
  }

  /// Vérifie [raw] (4 à 8 chiffres : la longueur est un paramètre du serveur).
  Future<void> verify(String raw) async {
    final String? phone = state.phoneNumber;
    final String? requestId = state.otpRequestId;
    if (state.busy || phone == null || requestId == null) return;
    if (_isBlocked()) return;
    final String code = raw.replaceAll(RegExp(r'\s'), '');
    if (!_codePattern.hasMatch(code)) {
      state = state.copyWith(
        error: () => LoginError.otpInvalid,
        retryAfter: () => null,
        codeResets: state.codeResets + 1,
      );
      return;
    }
    final int attempt = ++_attempt;
    state = state.copyWith(busy: true, error: () => null, retryAfter: () => null);
    // Capturés avant les attentes : l'écran peut se fermer pendant l'appel, la
    // session, elle, doit recevoir les jetons obtenus.
    final PassengerAuthApi api = ref.read(passengerAuthApiProvider);
    final SessionController session = ref.read(sessionControllerProvider.notifier);
    final SessionGrant grant;
    try {
      grant = await api.verifyOtp(otpRequestId: requestId, phoneNumber: phone, code: code);
    } on Object catch (error) {
      if (ref.mounted && attempt == _attempt) _fail(error);
      return;
    }
    // Tentative remplacée (« Changer de numéro » pendant l'appel) : ses jetons ne
    // doivent pas ouvrir la session. Une simple fermeture de l'écran ne change pas
    // la tentative : la session, elle, reçoit les jetons obtenus.
    if (attempt != _attempt) return;
    bool opened = true;
    try {
      await session.signIn(grant);
    } on Object {
      opened = false;
    }
    if (!ref.mounted) return;
    if (!opened) {
      if (attempt != _attempt) return;
      state = state.copyWith(busy: false, error: () => LoginError.sessionFailed);
      return;
    }
    if (attempt != _attempt) return;
    _requestKey = null;
    _requestPhone = null;
    state = const LoginState(signedIn: true);
  }

  bool _isBlocked() {
    final DateTime? until = state.blockedUntil;
    return until != null && _now().isBefore(until);
  }

  Future<void> _requestCode(String phone) async {
    if (_isBlocked()) return;
    if (_requestKey == null || _requestPhone != phone) {
      _requestKey = IdempotencyKey.generate();
      _requestPhone = phone;
    }
    final int attempt = ++_attempt;
    state = state.copyWith(busy: true, error: () => null, retryAfter: () => null);
    final OtpRequestCreated created;
    try {
      created = await ref.read(passengerAuthApiProvider).requestOtp(
        phoneNumber: phone,
        idempotencyKey: _requestKey!,
      );
    } on Object catch (error) {
      if (ref.mounted && attempt == _attempt) _fail(error, phone: phone);
      return;
    }
    if (!ref.mounted || attempt != _attempt) return;
    _requestKey = null;
    state = LoginState(
      step: LoginStep.code,
      phoneNumber: phone,
      otpRequestId: created.otpRequestId,
      expiresAt: created.expiresAt,
      resendAvailableAt: created.resendAvailableAt,
      codeResets: state.codeResets + 1,
    );
  }

  /// Classe l'erreur et met l'état à jour. Aucun texte du serveur n'est gardé.
  void _fail(Object error, {String? phone}) {
    LoginError kind = LoginError.generic;
    Duration? retryAfter;
    if (error is NetworkUnavailable) {
      kind = LoginError.offline;
    } else if (error is ApiProblem) {
      retryAfter = error.retryAfter;
      kind = switch (error.code) {
        'OTP_INVALID' => LoginError.otpInvalid,
        'OTP_EXPIRED' => LoginError.otpExpired,
        'OTP_LOCKED' => LoginError.otpLocked,
        'RATE_LIMITED' => LoginError.rateLimited,
        'OTP_RESEND_TOO_SOON' => LoginError.resendTooSoon,
        'ACCOUNT_DISABLED' => LoginError.accountDisabled,
        'INVALID_PHONE_NUMBER' => LoginError.invalidPhone,
        _ => switch (error.status) {
          429 => LoginError.rateLimited,
          400 || 422 => phone != null ? LoginError.invalidPhone : LoginError.otpInvalid,
          403 => LoginError.accountDisabled,
          _ when error.kind == ApiErrorKind.retryNow || error.kind == ApiErrorKind.retryAfter =>
            LoginError.serviceUnavailable,
          _ => LoginError.generic,
        },
      };
    }
    final DateTime now = _now();
    final bool blocks = kind == LoginError.otpLocked || kind == LoginError.rateLimited;
    state = state.copyWith(
      busy: false,
      error: () => kind,
      retryAfter: () => retryAfter,
      blockedUntil: blocks && retryAfter != null ? () => now.add(retryAfter!) : null,
      resendAvailableAt: kind == LoginError.resendTooSoon && retryAfter != null
          ? () => now.add(retryAfter!)
          : null,
      // Un code incorrect (ou jugé tel) ou un blocage : la saisie est effacée.
      codeResets: kind == LoginError.otpInvalid || kind == LoginError.otpLocked
          ? state.codeResets + 1
          : null,
    );
  }
}
