import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../auth/keystore_client_assertion_signer.dart';
import 'commissioning_controller.dart';
import 'commissioning_widgets.dart';

/// Saisie de l'identifiant de la fiche (premier lancement). Le texte est collé par le
/// technicien ; le presse-papiers n'est lu qu'au toucher de « Coller l'identifiant ».
/// Aucune adresse n'est demandée ni affichée : elles sont figées à la compilation.
class CommissioningEntryScreen extends StatefulWidget {
  const CommissioningEntryScreen({super.key, required this.controller});

  final CommissioningController controller;

  @override
  State<CommissioningEntryScreen> createState() => _CommissioningEntryScreenState();
}

class _CommissioningEntryScreenState extends State<CommissioningEntryScreen> {
  late final TextEditingController _text;
  final GlobalKey _refusal = GlobalKey();
  bool _wasRefused = false;

  CommissioningController get _controller => widget.controller;

  @override
  void initState() {
    super.initState();
    _text = TextEditingController(text: _controller.state.draft);
  }

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  Future<void> _paste() async {
    final ClipboardData? data = await Clipboard.getData(Clipboard.kTextPlain);
    final String? pasted = data?.text;
    if (pasted == null || !mounted) return;
    _text.value = TextEditingValue(text: pasted, selection: TextSelection.collapsed(offset: pasted.length));
    _controller.editDraft(pasted);
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(listenable: _controller, builder: _buildScreen);

  Widget _buildScreen(BuildContext context, Widget? child) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    final CommissioningController controller = _controller;
    final bool empty = _text.text.trim().isEmpty;
    final bool refused = controller.state.formatRefused && !empty;
    if (refused && !_wasRefused) {
      // Un refus qu'on ne voit pas n'est pas annoncé : la feuille défile jusqu'au message, au-dessus du pied fixe.
      WidgetsBinding.instance.addPostFrameCallback((Duration _) {
        final BuildContext? target = _refusal.currentContext;
        final RenderObject? box = target?.findRenderObject();
        final ScrollableState? scrollable = target == null ? null : Scrollable.maybeOf(target);
        if (!mounted || target == null || box is! RenderBox || scrollable == null) return;
        // Centré quand il tient dans la zone visible ; sinon le haut du message (son titre) est aligné en haut.
        final double alignment = box.size.height > scrollable.position.viewportDimension ? 0 : 0.5;
        unawaited(Scrollable.ensureVisible(target, duration: const Duration(milliseconds: 150), alignment: alignment));
      });
    }
    _wasRefused = refused;
    return RecetteScaffold(
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          RecetteTitle(l10n.commissioningTitle),
          const SizedBox(height: FidjuSpacing.xs),
          Text(l10n.commissioningSubtitle, style: theme.bodyLarge!.copyWith(color: FidjuColors.gray600)),
          const SizedBox(height: FidjuSpacing.lg),
          ExcludeSemantics(child: Text(l10n.commissioningFieldLabel, style: theme.labelMedium!.copyWith(fontWeight: FontWeight.w700))),
          const SizedBox(height: FidjuSpacing.sm),
          Semantics(
            label: l10n.commissioningFieldLabel,
            child: TextField(
              controller: _text,
              minLines: 3,
              maxLines: 3,
              autocorrect: false,
              enableSuggestions: false,
              enableIMEPersonalizedLearning: false,
              textCapitalization: TextCapitalization.none,
              keyboardType: TextInputType.multiline,
              style: commissioningFieldStyle(),
              onChanged: controller.editDraft,
              decoration: InputDecoration(
                hintText: l10n.commissioningHint,
                hintStyle: theme.bodyLarge!.copyWith(color: FidjuColors.gray600),
                filled: true,
                fillColor: FidjuColors.gray50,
                contentPadding: const EdgeInsets.all(FidjuSpacing.lg),
                enabledBorder: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(FidjuRadii.field),
                  borderSide: refused
                      ? const BorderSide(color: FidjuColors.black, width: 3)
                      : const BorderSide(color: FidjuColors.gray200, width: 1.5),
                ),
                focusedBorder: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(FidjuRadii.field),
                  borderSide: const BorderSide(color: FidjuColors.black, width: 3),
                ),
              ),
            ),
          ),
          if (refused) ...<Widget>[
            const SizedBox(height: FidjuSpacing.md),
            KeyedSubtree(
              key: _refusal,
              child: RecetteWarning(title: l10n.commissioningRefusedTitle, text: l10n.commissioningRefusedText),
            ),
          ],
          const SizedBox(height: FidjuSpacing.md),
          const ExpectedFormat(),
          const SizedBox(height: FidjuSpacing.md),
          FidjuButton(
            label: l10n.commissioningPaste,
            icon: Icons.content_paste,
            variant: FidjuButtonVariant.secondary,
            onPressed: () => unawaited(_paste()),
          ),
        ],
      ),
      actions: <Widget>[
        RecetteReason(
          icon: empty ? Icons.info_outline : Icons.lock_outline,
          text: empty ? l10n.commissioningEmptyReason : l10n.commissioningReadyReason,
        ),
        if (empty)
          RecetteInactiveButton(label: l10n.commissioningValidate)
        else
          FidjuButton(
            label: l10n.commissioningValidate,
            onPressed: () => unawaited(controller.submit(_text.text)),
          ),
      ],
    );
  }
}

/// Anneau jaune de la création de la clé (64 dp).
class _KeyRing extends StatelessWidget {
  const _KeyRing();

  @override
  Widget build(BuildContext context) => const ExcludeSemantics(
    child: SizedBox.square(
      dimension: 64,
      child: CircularProgressIndicator(color: FidjuColors.yellow, backgroundColor: FidjuColors.gray200, strokeWidth: 6),
    ),
  );
}

/// Carte « identifiant pas encore verrouillé » rappelée pendant la préparation et après un échec.
class _UnlockedIdCard extends StatelessWidget {
  const _UnlockedIdCard(this.clientId);

  final String clientId;

  @override
  Widget build(BuildContext context) => RecetteCard(
    icon: Icons.info_outline,
    label: AppLocalizations.of(context).commissioningNotLockedYet,
    children: <Widget>[ClientIdText(clientId)],
  );
}

/// Préparation de la clé : le téléphone crée sa clé ; rien n'est encore verrouillé.
class CommissioningPreparingScreen extends StatelessWidget {
  const CommissioningPreparingScreen({super.key, required this.clientId});

  final String clientId;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    final String id = clientId;
    return RecetteScaffold(
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          const Center(child: _KeyRing()),
          const SizedBox(height: FidjuSpacing.md),
          Semantics(
            liveRegion: true,
            header: true,
            child: Text(l10n.commissioningPreparingTitle, textAlign: TextAlign.center, style: theme.headlineLarge),
          ),
          const SizedBox(height: FidjuSpacing.sm),
          Text(l10n.commissioningPreparingText, textAlign: TextAlign.center, style: theme.bodyLarge),
          const SizedBox(height: FidjuSpacing.lg),
          _UnlockedIdCard(id),
        ],
      ),
      actions: <Widget>[RecetteInactiveButton(label: '${l10n.commissioningPreparingButton}…')],
    );
  }
}

/// La clé n'a pas pu être créée : rien n'est verrouillé, l'identifiant reste modifiable.
class CommissioningFailureScreen extends StatelessWidget {
  const CommissioningFailureScreen({super.key, required this.controller});

  final CommissioningController controller;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    final String id = controller.state.clientId ?? '';
    return RecetteScaffold(
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          const Center(child: _WarningDisc()),
          const SizedBox(height: FidjuSpacing.md),
          Semantics(
            liveRegion: true,
            header: true,
            child: Text(l10n.commissioningFailureTitle, textAlign: TextAlign.center, style: theme.headlineLarge),
          ),
          const SizedBox(height: FidjuSpacing.sm),
          Text(l10n.commissioningFailureText, textAlign: TextAlign.center, style: theme.bodyLarge),
          const SizedBox(height: FidjuSpacing.lg),
          _UnlockedIdCard(id),
          const SizedBox(height: FidjuSpacing.md),
          RecetteReason(icon: Icons.info_outline, text: l10n.commissioningFailureNext),
        ],
      ),
      actions: <Widget>[
        FidjuButton(
          label: l10n.loginRetry,
          icon: Icons.refresh,
          onPressed: () => unawaited(controller.retry()),
        ),
        FidjuButton(
          label: l10n.commissioningEditId,
          variant: FidjuButtonVariant.secondary,
          onPressed: controller.editId,
        ),
      ],
    );
  }
}

/// Rond jaune clair au pictogramme d'alerte (même rond que l'écran de connexion refusée).
class _WarningDisc extends StatelessWidget {
  const _WarningDisc();

  @override
  Widget build(BuildContext context) => const ExcludeSemantics(
    child: DecoratedBox(
      decoration: BoxDecoration(
        color: FidjuColors.yellowLight,
        shape: BoxShape.circle,
        border: Border.fromBorderSide(BorderSide(color: FidjuColors.yellow, width: 3)),
      ),
      child: SizedBox.square(
        dimension: 76,
        child: Icon(Icons.warning_amber_rounded, size: 40, color: FidjuColors.black),
      ),
    ),
  );
}

/// Façon de présenter l'écran de la clé.
enum CommissioningKeyMode {
  /// Juste après la création : « Clé créée ».
  created,

  /// La clé n'est plus celle du verrouillage : « Clé remplacée ».
  replaced,

  /// Rouvert par la porte « Identifiant et clé » : « Clé du téléphone ».
  reopened,
}

/// Identifiant verrouillé, empreinte et clé publique : les seules données de la clé qui
/// s'affichent. La clé privée ne quitte jamais le Keystore.
class CommissioningKeyDetails extends StatelessWidget {
  const CommissioningKeyDetails({
    super.key,
    required this.mode,
    required this.clientId,
    required this.publicKey,
    required this.onContinue,
  });

  final CommissioningKeyMode mode;
  final String clientId;
  final TabletPublicKey publicKey;

  /// « Aller à la connexion ».
  final VoidCallback onContinue;

  Future<void> _copy(BuildContext context) async {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final ScaffoldMessengerState messenger = ScaffoldMessenger.of(context);
    // Seule écriture dans le presse-papiers de l'app : le PEM de la clé publique, qui n'est pas un secret.
    await Clipboard.setData(ClipboardData(text: publicKey.pem));
    messenger.showSnackBar(SnackBar(content: Text(l10n.commissioningCopied)));
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final (String title, IconData? icon, Color? color, String foot, IconData footIcon) = switch (mode) {
      CommissioningKeyMode.created => (
        l10n.commissioningKeyCreated,
        Icons.check,
        FidjuColors.green,
        l10n.commissioningEnrolNow,
        Icons.warning_amber_rounded,
      ),
      CommissioningKeyMode.replaced => (
        l10n.commissioningReplacedTitle,
        Icons.warning_amber_rounded,
        FidjuColors.black,
        l10n.commissioningReplacedNote,
        Icons.warning_amber_rounded,
      ),
      CommissioningKeyMode.reopened => (
        l10n.commissioningKeyTitle,
        null,
        null,
        l10n.commissioningEnrolIf,
        Icons.warning_amber_rounded,
      ),
    };
    return RecetteScaffold(
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          RecetteTitle(title, icon: icon, color: color),
          const SizedBox(height: FidjuSpacing.md),
          RecetteCard(
            icon: Icons.lock_outline,
            label: l10n.commissioningLocked,
            children: <Widget>[ClientIdText(clientId), RecetteCaption(l10n.commissioningIdCaption)],
          ),
          const SizedBox(height: FidjuSpacing.md),
          RecetteCard(
            icon: Icons.verified_user_outlined,
            label: l10n.commissioningFingerprint,
            children: <Widget>[
              FingerprintText(publicKey.fingerprint),
              RecetteCaption(l10n.commissioningFingerprintCaption),
            ],
          ),
          const SizedBox(height: FidjuSpacing.md),
          RecetteCard(
            icon: Icons.description_outlined,
            label: l10n.commissioningPublicKey,
            children: <Widget>[
              PemBox(publicKey.pem),
              // Builder : le message est confié au messager de la zone défilante (RecetteScaffold), non à celui de l'écran.
              Builder(
                builder: (BuildContext inner) => FidjuButton(
                  label: l10n.commissioningCopy,
                  icon: Icons.content_copy,
                  variant: FidjuButtonVariant.secondary,
                  onPressed: () => unawaited(_copy(inner)),
                ),
              ),
            ],
          ),
        ],
      ),
      actions: <Widget>[
        RecetteReason(icon: footIcon, text: foot),
        FidjuButton(label: l10n.commissioningGoToLogin, onPressed: onContinue),
      ],
    );
  }
}

/// Écran « Clé du téléphone » ouvert par la porte « Identifiant et clé » de la connexion de
/// recette : identifiant verrouillé, aucune saisie. La clé est relue du Keystore à chaque
/// ouverture ; si elle n'est plus celle du verrouillage, l'alerte « Clé remplacée » persiste
/// jusqu'à la première connexion réussie.
class CommissioningKeyScreen extends ConsumerWidget {
  const CommissioningKeyScreen({super.key, required this.onContinue});

  /// « Aller à la connexion » : retour à l'écran de connexion.
  final VoidCallback onContinue;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    return ref
        .watch(commissioningKeyViewProvider)
        .when(
          data: (CommissioningKeyView view) => CommissioningKeyDetails(
            mode: view.replaced ? CommissioningKeyMode.replaced : CommissioningKeyMode.reopened,
            clientId: view.clientId,
            publicKey: view.key,
            onContinue: onContinue,
          ),
          loading: () => RecetteScaffold(
            body: const Center(child: _KeyRing()),
            actions: <Widget>[RecetteInactiveButton(label: l10n.commissioningGoToLogin)],
          ),
          error: (Object error, StackTrace stack) => RecetteScaffold(
            body: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                const Center(child: _WarningDisc()),
                const SizedBox(height: FidjuSpacing.md),
                Semantics(
                  liveRegion: true,
                  header: true,
                  child: Text(l10n.commissioningKeyUnreadableTitle, textAlign: TextAlign.center, style: theme.headlineLarge),
                ),
                const SizedBox(height: FidjuSpacing.sm),
                Text(l10n.commissioningKeyUnreadableText, textAlign: TextAlign.center, style: theme.bodyLarge),
              ],
            ),
            actions: <Widget>[
              FidjuButton(
                label: l10n.loginRetry,
                icon: Icons.refresh,
                onPressed: () => ref.invalidate(commissioningKeyViewProvider),
              ),
              FidjuButton(
                label: l10n.commissioningGoToLogin,
                variant: FidjuButtonVariant.secondary,
                onPressed: onContinue,
              ),
            ],
          ),
        );
  }
}
