import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/secure_store.dart';
import '../auth/driver_auth_config.dart';
import '../auth/keystore_client_assertion_signer.dart';
import '../auth/tablet_client_id.dart';
import 'commissioning_store.dart';
import 'recette_build.dart';
import 'tablet_key_source.dart';

/// Vrai dans une compilation de recette : la porte « Identifiant et clé » et la route de
/// l'écran de la clé n'existent que si ce réglage est vrai. Faux par défaut ; seule la racine
/// de la compilation de recette le passe à vrai (`recetteAppOverrides`).
final Provider<bool> recetteModeProvider = Provider<bool>((Ref ref) => false);

/// Stockage de l'identifiant verrouillé et de l'empreinte, lu par l'écran de la clé.
final Provider<CommissioningStore> commissioningStoreProvider = Provider<CommissioningStore>(
  (Ref ref) => CommissioningStore(ref.watch(chauffeurSecureStoreProvider)),
);

/// Clé du téléphone, lue par l'écran de la clé (Android Keystore).
final Provider<TabletKeySource> tabletKeySourceProvider = Provider<TabletKeySource>(
  (Ref ref) => const KeystoreTabletKeySource(),
);

/// Étape de la mise en service au démarrage.
enum CommissioningPhase {
  /// Lecture de l'enregistrement et de la clé.
  checking,

  /// Saisie de l'identifiant de la fiche.
  entry,

  /// Création de la clé ; l'identifiant n'est pas encore verrouillé.
  preparing,

  /// La clé n'a pas pu être créée ; rien n'est verrouillé.
  keyFailure,

  /// Clé créée et identifiant verrouillé : empreinte et clé à montrer au technicien.
  keyCreated,

  /// L'identifiant est verrouillé mais la clé du Keystore n'est plus celle du verrouillage.
  keyReplaced,

  /// L'enregistrement est illisible : aucune réécriture, l'app ne démarre pas.
  unreadable,

  /// Mise en service faite : l'app démarre avec [CommissioningState.config].
  ready,
}

/// État de la mise en service. Ne figure dans aucun journal : [toString] est neutre.
class CommissioningState {
  const CommissioningState({
    required this.phase,
    this.draft = '',
    this.formatRefused = false,
    this.clientId,
    this.key,
    this.config,
  });

  final CommissioningPhase phase;

  /// Texte du champ d'identifiant, gardé quand l'écran est reconstruit.
  final String draft;

  /// Le dernier « Valider » a été refusé : format incorrect. Rien n'a été enregistré.
  final bool formatRefused;

  /// Identifiant validé (préparation, échec, clé créée, clé remplacée).
  final String? clientId;

  /// Clé du téléphone (clé créée, clé remplacée).
  final TabletPublicKey? key;

  /// Configuration de connexion complète ([CommissioningPhase.ready]).
  final DriverAuthConfig? config;

  @override
  String toString() => 'CommissioningState(${phase.name})';
}

/// Mise en service du téléphone de test en recette (ADR 0087, issue #641).
///
/// - Premier lancement : saisie de l'identifiant, création de la clé dans le Keystore,
///   puis verrouillage de l'identifiant et de l'empreinte **ensemble** (une seule écriture :
///   si la clé n'a pas pu être créée, rien n'est verrouillé).
/// - Démarrages suivants : l'empreinte de la clé du Keystore est comparée à celle du
///   verrouillage, avant la connexion. Un écart ouvre « Clé remplacée ».
/// - Une fois l'identifiant verrouillé, aucun chemin de l'app ne le change.
class CommissioningController extends ChangeNotifier {
  CommissioningController({
    required this.store,
    required this.keys,
    required this.buildConfig,
  });

  final CommissioningStore store;
  final TabletKeySource keys;

  /// Origine de Keycloak et adresse de retour figées à la compilation.
  final RecetteBuildConfig buildConfig;

  CommissioningState _state = const CommissioningState(phase: CommissioningPhase.checking);

  CommissioningState get state => _state;

  void _set(CommissioningState next) {
    _state = next;
    notifyListeners();
  }

  /// Lit l'enregistrement et la clé : saisie, « Clé remplacée » ou connexion directe.
  Future<void> start() async {
    final CommissioningRecord? record;
    try {
      record = await store.read();
    } on Object {
      _set(const CommissioningState(phase: CommissioningPhase.unreadable));
      return;
    }
    if (record == null) {
      _set(const CommissioningState(phase: CommissioningPhase.entry));
      return;
    }
    TabletPublicKey? key;
    try {
      key = await keys.read();
    } on Object {
      // Le contrôle est une information pour le technicien, pas une barrière : si le
      // Keystore ne répond pas, la connexion tente sa chance et dira l'échec.
      key = null;
    }
    if (key != null && key.fingerprint != record.fingerprint) {
      _set(CommissioningState(phase: CommissioningPhase.keyReplaced, clientId: record.clientId, key: key));
      return;
    }
    _enter(record.clientId);
  }

  /// Le texte du champ change : la ligne de refus disparaît avec la frappe.
  void editDraft(String text) {
    if (_state.phase != CommissioningPhase.entry) return;
    _set(CommissioningState(phase: CommissioningPhase.entry, draft: text));
  }

  /// « Valider l'identifiant » : le format est contrôlé avant tout enregistrement.
  Future<void> submit(String text) async {
    if (_state.phase != CommissioningPhase.entry) return;
    final String id = text.trim();
    if (!isTabletClientId(id)) {
      _set(CommissioningState(phase: CommissioningPhase.entry, draft: text, formatRefused: true));
      return;
    }
    await _createKey(id, draft: text);
  }

  /// « Réessayer » après un échec de création.
  Future<void> retry() async {
    final String? id = _state.clientId;
    if (_state.phase != CommissioningPhase.keyFailure || id == null) return;
    await _createKey(id, draft: _state.draft);
  }

  /// « Modifier l'identifiant » après un échec : rien n'était verrouillé.
  void editId() {
    if (_state.phase != CommissioningPhase.keyFailure) return;
    _set(CommissioningState(phase: CommissioningPhase.entry, draft: _state.draft));
  }

  Future<void> _createKey(String id, {required String draft}) async {
    _set(CommissioningState(phase: CommissioningPhase.preparing, draft: draft, clientId: id));
    final TabletPublicKey key;
    try {
      key = await keys.read();
      await store.lock(clientId: id, fingerprint: key.fingerprint);
    } on CommissioningLockedException {
      // Un enregistrement existe déjà (autre chemin, redémarrage) : il n'est pas remplacé.
      await start();
      return;
    } on Object {
      _set(CommissioningState(phase: CommissioningPhase.keyFailure, draft: draft, clientId: id));
      return;
    }
    _set(CommissioningState(phase: CommissioningPhase.keyCreated, clientId: id, key: key));
  }

  /// « Aller à la connexion », depuis « Clé créée » ou « Clé remplacée ».
  void continueToLogin() {
    final String? id = _state.clientId;
    if (id == null) return;
    if (_state.phase != CommissioningPhase.keyCreated && _state.phase != CommissioningPhase.keyReplaced) return;
    _enter(id);
  }

  void _enter(String clientId) {
    try {
      final DriverAuthConfig config = buildConfig.withClientId(clientId);
      _set(CommissioningState(phase: CommissioningPhase.ready, clientId: clientId, config: config));
    } on DriverAuthConfigException {
      _set(const CommissioningState(phase: CommissioningPhase.unreadable));
    }
  }

  /// À appeler après chaque connexion réussie : si la clé n'est plus celle du verrouillage,
  /// la connexion vient de prouver que Keycloak connaît la nouvelle ; son empreinte est
  /// enregistrée et l'alerte « Clé remplacée » prend fin. Sans effet si la clé n'a pas changé.
  /// Ne lève jamais : un échec ici ne doit pas gêner la connexion.
  Future<void> onSignedIn() async {
    try {
      final CommissioningRecord? record = await store.read();
      if (record == null) return;
      final TabletPublicKey key = await keys.read();
      if (key.fingerprint != record.fingerprint) await store.replaceFingerprint(key.fingerprint);
    } on Object {
      // Au mieux : l'alerte restera affichée au prochain démarrage.
    }
  }
}

/// Ce que montre l'écran « Clé du téléphone » ouvert par la porte « Identifiant et clé ».
class CommissioningKeyView {
  const CommissioningKeyView({required this.clientId, required this.key, required this.replaced});

  final String clientId;
  final TabletPublicKey key;

  /// La clé actuelle n'est pas celle du verrouillage : « Clé remplacée » persiste jusqu'à la
  /// première connexion réussie.
  final bool replaced;
}

/// Lecture à chaque ouverture de l'écran, sur la clé du Keystore (jamais sur un texte gardé).
final FutureProvider<CommissioningKeyView> commissioningKeyViewProvider =
    FutureProvider.autoDispose<CommissioningKeyView>((Ref ref) async {
      final CommissioningRecord? record = await ref.read(commissioningStoreProvider).read();
      if (record == null) throw const CommissioningStoreException();
      final TabletPublicKey key = await ref.read(tabletKeySourceProvider).read();
      return CommissioningKeyView(
        clientId: record.clientId,
        key: key,
        replaced: key.fingerprint != record.fingerprint,
      );
    });
