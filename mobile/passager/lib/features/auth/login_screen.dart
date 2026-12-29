import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../l10n/generated/app_localizations.dart';
import '../account/account_deletion_controller.dart';
import '../account/account_deletion_state.dart';
import '../alert/alert_status_strip.dart';
import 'durations.dart';
import 'login_controller.dart';
import 'phone_number.dart';
import 'privacy_policy.dart';
import 'return_location.dart';

/// Connexion du passager : « Votre numéro », puis « Votre code ».
///
/// Un seul chemin d'adresse (`/connexion`), sans donnée personnelle ; les deux
/// écrans se suivent dans la même route. Le retour (système) depuis le code ramène
/// à la saisie du numéro. [returnTo] est la route d'origine, validée par
/// [safeReturnLocation].
class LoginScreen extends ConsumerStatefulWidget {
  const LoginScreen({super.key, this.returnTo});

  final String? returnTo;

  @override
  ConsumerState<LoginScreen> createState() => _LoginScreenState();
}

class _LoginScreenState extends ConsumerState<LoginScreen> {
  final TextEditingController _phone = TextEditingController();
  final TextEditingController _code = TextEditingController();
  Timer? _timer;
  int _seenCodeResets = 0;

  @override
  void dispose() {
    _timer?.cancel();
    _phone.dispose();
    _code.dispose();
    super.dispose();
  }

  DateTime _now() => ref.read(sessionClockProvider)();

  /// Un tic par seconde tant qu'un compte à rebours est affiché.
  void _syncTimer(LoginState login) {
    final DateTime now = _now();
    final bool needed =
        (login.blockedUntil?.isAfter(now) ?? false) ||
        (login.step == LoginStep.code && (login.resendAvailableAt?.isAfter(now) ?? false));
    if (needed && _timer == null) {
      _timer = Timer.periodic(const Duration(seconds: 1), (Timer _) {
        if (mounted) setState(() {});
      });
    } else if (!needed) {
      _timer?.cancel();
      _timer = null;
    }
  }

  @override
  Widget build(BuildContext context) {
    final LoginState login = ref.watch(loginControllerProvider);
    final LoginController controller = ref.read(loginControllerProvider.notifier);
    final AppLocalizations l10n = AppLocalizations.of(context);
    ref.listen<LoginState>(loginControllerProvider, (LoginState? previous, LoginState next) {
      if (next.signedIn && !(previous?.signedIn ?? false)) {
        context.go(safeReturnLocation(widget.returnTo));
      }
      // Code consommé : le champ disparaît, le clavier se ferme.
      if (next.codeStatus != CodeStatus.usable && previous?.codeStatus == CodeStatus.usable) {
        FocusManager.instance.primaryFocus?.unfocus();
      }
    });
    if (login.codeResets != _seenCodeResets) {
      _seenCodeResets = login.codeResets;
      _code.clear();
    }
    _syncTimer(login);
    final DateTime now = _now();
    final TextTheme text = FidjuTypography.of(context);
    final bool codeStep = login.step == LoginStep.code;
    final SessionState? session = ref.watch(sessionControllerProvider).value;
    final bool offlineBanner =
        login.error == LoginError.offline && login.codeStatus == CodeStatus.usable;
    // Écran ouvert parce que la session a pris fin : il le dit, à l'étape du numéro seulement.
    // Un compte désactivé a son propre message ; un seul bandeau vif à la fois (« Pas de réseau »
    // passe devant, le texte revient avec lui).
    final bool sessionEndedBanner =
        !codeStep &&
        !offlineBanner &&
        session is SessionExpired &&
        session.reason != SessionEndReason.accountDisabled;
    // La suppression du compte ferme la session pour effacer : elle transmet alors le motif.
    final bool closedAsDisabled = ref.watch(
      accountDeletionProvider.select((DeletionState s) => s.accountDisabled),
    );
    final bool accountDisabledBanner =
        !codeStep &&
        !offlineBanner &&
        login.error != LoginError.accountDisabled &&
        (closedAsDisabled ||
            (session is SessionExpired && session.reason == SessionEndReason.accountDisabled));

    return PopScope(
      canPop: !codeStep,
      onPopInvokedWithResult: (bool didPop, Object? result) {
        if (!didPop) controller.changeNumber();
      },
      child: Scaffold(
        body: SafeArea(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(FidjuSpacing.xxl),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                Align(
                  alignment: Alignment.centerLeft,
                  child: FidjuLogo(semanticLabel: l10n.appTitle, width: 140),
                ),
                const SizedBox(height: FidjuSpacing.xxxl),
                if (offlineBanner) ...<Widget>[
                  OfflineBanner(
                    message: codeStep ? l10n.loginOfflineBannerVerify : l10n.loginOfflineBanner,
                  ),
                  const SizedBox(height: FidjuSpacing.lg),
                ] else if (sessionEndedBanner) ...<Widget>[
                  StatusBanner(
                    key: const ValueKey<String>('login-session-ended'),
                    message: l10n.loginSessionEndedBanner,
                    variant: StatusBannerVariant.warning,
                  ),
                  const SizedBox(height: FidjuSpacing.lg),
                ] else if (accountDisabledBanner) ...<Widget>[
                  StatusBanner(
                    key: const ValueKey<String>('login-account-disabled'),
                    message: l10n.loginErrorAccountDisabled,
                    variant: StatusBannerVariant.error,
                  ),
                  const SizedBox(height: FidjuSpacing.lg),
                ],
                // Session expirée avec une alerte en attente (L1-SAF-01).
                const AlertNotice(rideId: null),
                Semantics(
                  header: true,
                  child: Text(
                    codeStep ? l10n.loginCodeTitle : l10n.loginPhoneTitle,
                    style: text.headlineLarge,
                  ),
                ),
                const SizedBox(height: FidjuSpacing.sm),
                if (codeStep && login.codeStatus != CodeStatus.usable)
                  const SizedBox.shrink()
                else if (codeStep)
                  Semantics(
                    label: l10n.loginCodeSentToSemantics(
                      PhoneNumber.lastTwoDigits(login.phoneNumber!),
                    ),
                    excludeSemantics: true,
                    child: Text(
                      l10n.loginCodeSentTo(PhoneNumber.masked(login.phoneNumber!)),
                      style: text.bodyLarge,
                    ),
                  )
                else
                  Text(l10n.loginPhoneIntro, style: text.bodyLarge),
                const SizedBox(height: FidjuSpacing.xxl),
                if (codeStep)
                  _codeStep(context, l10n, login, controller, now)
                else
                  _phoneStep(context, l10n, login, controller, now),
              ],
            ),
          ),
        ),
      ),
    );
  }

  bool _blocked(LoginState login, DateTime now) => login.blockedUntil?.isAfter(now) ?? false;

  /// Raison affichée sous le bouton désactivé pendant un blocage : la cause et le
  /// temps restant, une seule fois (rien sous le champ).
  String _blockedReason(AppLocalizations l10n, LoginState login, DateTime now) {
    final String time = formatRemaining(l10n, login.blockedUntil!.difference(now));
    return login.error == LoginError.rateLimited
        ? l10n.loginErrorRateLimited(time)
        : l10n.loginErrorOtpLocked(time);
  }

  Widget _phoneStep(
    BuildContext context,
    AppLocalizations l10n,
    LoginState login,
    LoginController controller,
    DateTime now,
  ) {
    final bool blocked = _blocked(login, now);
    final String? error = _errorText(l10n, login);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        FidjuTextField(
          label: l10n.loginPhoneLabel,
          semanticsLabel: l10n.loginPhoneSemanticsLabel,
          icon: Icons.phone_outlined,
          prefixText: '+221\u00a0',
          privateInput: true,
          autofillHints: const <String>[AutofillHints.telephoneNumberNational],
          hintText: l10n.loginPhoneHint,
          controller: _phone,
          keyboardType: TextInputType.phone,
          textInputAction: TextInputAction.done,
          errorText: error,
          onSubmitted: (String value) => controller.submitPhone(value),
        ),
        const SizedBox(height: FidjuSpacing.md),
        Text(l10n.loginPrivacyNotice, style: FidjuTypography.of(context).bodyMedium),
        // Aligné à gauche sous le texte ; le décalage reprend le remplissage du lien
        // pour que l'icône tombe sur le bord du texte (la zone tactile reste de 48 dp).
        Align(
          alignment: Alignment.centerLeft,
          child: IntrinsicWidth(
            child: Transform.translate(
              offset: const Offset(-FidjuSpacing.md, 0),
              child: FidjuButton(
                label: l10n.loginPrivacyLink,
                icon: Icons.open_in_new,
                variant: FidjuButtonVariant.link,
                onPressed: () => ref.read(privacyLinkOpenerProvider)(privacyPolicyUri),
              ),
            ),
          ),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        FidjuButton(
          label: l10n.loginSendCode,
          icon: Icons.sms_outlined,
          onPressed: login.busy || blocked ? null : () => controller.submitPhone(_phone.text),
          busy: login.busy,
          disabledReason: login.busy
              ? l10n.loginSending
              : blocked
              ? _blockedReason(l10n, login, now)
              : null,
        ),
      ],
    );
  }

  Widget _codeStep(
    BuildContext context,
    AppLocalizations l10n,
    LoginState login,
    LoginController controller,
    DateTime now,
  ) {
    final bool blocked = _blocked(login, now);
    final DateTime? resendAt = login.resendAvailableAt;
    final bool resendWaiting = resendAt != null && resendAt.isAfter(now);
    final bool refused = login.codeStatus == CodeStatus.spentRefused;
    final bool spentRetryable = login.codeStatus == CodeStatus.spentRetryable;
    final bool spent = refused || spentRetryable;
    // Code consommé : ni champ, ni libellé, ni « Code envoyé au… », un seul bandeau
    // (une seule zone vive) qui dit pourquoi, et un seul geste.
    final Widget? banner = spent ? _spentBanner(l10n, login) : null;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        if (banner != null)
          banner
        else
          FidjuTextField(
            label: l10n.loginCodeLabel,
            icon: Icons.password_outlined,
            hintText: l10n.loginCodeHint,
            privateInput: true,
            autofillHints: const <String>[AutofillHints.oneTimeCode],
            controller: _code,
            keyboardType: TextInputType.number,
            textInputAction: TextInputAction.done,
            errorText: _errorText(l10n, login),
            onSubmitted: blocked ? null : (String value) => controller.verify(value),
          ),
        const SizedBox(height: FidjuSpacing.xxl),
        if (refused)
          // Un nouveau code donnerait le même refus : seul le changement de numéro mène plus loin.
          FidjuButton(
            label: l10n.loginChangeNumber,
            icon: Icons.edit_outlined,
            onPressed: login.busy ? null : controller.changeNumber,
            disabledReason: l10n.loginSending,
          )
        else if (spentRetryable)
          FidjuButton(
            label: l10n.loginAskNewCode,
            icon: Icons.refresh,
            onPressed: login.busy || blocked || resendWaiting ? null : controller.resend,
            busy: login.busy,
            disabledReason: login.busy
                ? l10n.loginSending
                : blocked
                ? _blockedReason(l10n, login, now)
                : resendWaiting
                ? l10n.loginResendIn(formatRemaining(l10n, resendAt.difference(now)))
                : l10n.loginSending,
          )
        else
          FidjuButton(
            label: l10n.loginSubmit,
            icon: Icons.login,
            onPressed: login.busy || blocked ? null : () => controller.verify(_code.text),
            busy: login.busy,
            disabledReason: login.busy
                ? l10n.loginVerifying
                : blocked
                ? _blockedReason(l10n, login, now)
                : null,
          ),
        const SizedBox(height: FidjuSpacing.lg),
        // Un nouveau code ne lève pas le blocage du numéro (contrat, `requestOtp`,
        // « Pendant le blocage ») : le renvoi n'est pas proposé tant qu'il dure. Il ne
        // l'est pas non plus quand le code est consommé : le bouton principal le dit.
        if (!blocked && !spent)
          FidjuButton(
            label: l10n.loginResend,
            variant: FidjuButtonVariant.link,
            onPressed: login.busy || resendWaiting ? null : controller.resend,
            disabledReason: login.busy
                ? l10n.loginSending
                : l10n.loginResendIn(formatRemaining(l10n, (resendAt ?? now).difference(now))),
          ),
        const SizedBox(height: FidjuSpacing.sm),
        // Refus : « Changer de numéro » est déjà le bouton principal, une seule fois à l'écran.
        if (!refused)
          FidjuButton(
            label: l10n.loginChangeNumber,
            variant: FidjuButtonVariant.link,
            onPressed: login.busy ? null : controller.changeNumber,
            disabledReason: l10n.loginSending,
          ),
      ],
    );
  }

  /// Bandeau d'erreur du code consommé : la cause, suivie du texte d'un échec du
  /// nouveau code (réseau, trop de demandes…) quand il y en a un, dans un seul message
  /// et donc une seule annonce pour le lecteur d'écran.
  Widget _spentBanner(AppLocalizations l10n, LoginState login) {
    final LoginError cause = login.spentCause ?? LoginError.generic;
    final String causeText = _textFor(l10n, cause, login) ?? l10n.loginErrorGeneric;
    final LoginError? current = login.error;
    final String? followUp = current == null || current == cause ? null : _errorText(l10n, login);
    return StatusBanner(
      message: followUp == null ? causeText : '$causeText $followUp',
      variant: StatusBannerVariant.error,
    );
  }

  /// Texte de l'erreur courante, sous le champ, une seule fois par cause : un
  /// blocage (`OTP_LOCKED`, `RATE_LIMITED` avec `Retry-After`) n'est dit que sous le
  /// bouton désactivé, avec le temps restant (voir `_blockedReason`).
  String? _errorText(AppLocalizations l10n, LoginState login) {
    final LoginError? error = login.error;
    return error == null ? null : _textFor(l10n, error, login);
  }

  String? _textFor(AppLocalizations l10n, LoginError error, LoginState login) {
    return switch (error) {
      LoginError.invalidPhone => l10n.loginErrorInvalidPhone,
      LoginError.otpInvalid => l10n.loginErrorOtpInvalid,
      LoginError.otpExpired => l10n.loginErrorOtpExpired,
      LoginError.otpLocked => login.blockedUntil != null ? null : l10n.loginErrorOtpLockedUnknown,
      LoginError.rateLimited =>
        login.blockedUntil != null ? null : l10n.loginErrorRateLimitedUnknown,
      // Code consommé, nouveau code demandé trop tôt : le bouton principal donne le délai.
      LoginError.resendTooSoon when login.codeStatus == CodeStatus.spentRetryable &&
          login.retryAfter != null => null,
      LoginError.resendTooSoon =>
        login.retryAfter == null
            ? l10n.loginErrorResendTooSoonUnknown
            : l10n.loginErrorResendTooSoon(formatRemaining(l10n, login.retryAfter!)),
      LoginError.accountDisabled => l10n.loginErrorAccountDisabled,
      LoginError.accountRefused => l10n.loginErrorAccountRefused,
      LoginError.verifyServiceDown => l10n.loginErrorVerifyUnavailable,
      LoginError.serviceUnavailable => l10n.loginErrorServiceUnavailable,
      LoginError.offline => l10n.loginErrorOffline,
      LoginError.sessionFailed => l10n.loginErrorSessionFailed,
      LoginError.generic => l10n.loginErrorGeneric,
    };
  }
}
