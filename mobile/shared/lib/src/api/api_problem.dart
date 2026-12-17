import 'dart:io' show HttpDate;

/// Erreur de validation d'un champ (`FieldError` du contrat).
class ApiFieldError {
  const ApiFieldError({required this.field, required this.message});

  /// Chemin du champ en notation pointée.
  final String field;
  final String message;
}

/// Classement d'une erreur pour l'interface.
enum ApiErrorKind {
  /// L'utilisateur peut corriger sa saisie (validation, code incorrect).
  userFixable,

  /// Panne passagère du serveur : renvoyer maintenant, avec la même clé.
  retryNow,

  /// Trop de demandes ou traitement en cours : renvoyer après le délai de
  /// [ApiProblem.retryAfter] (ou un délai raisonnable), avec la même clé.
  retryAfter,

  /// Jeton absent, invalide ou expiré : revenir à la connexion.
  authRequired,

  /// Refus définitif : ne pas renvoyer.
  definitive,

  /// Réponse hors du contrat (statut inattendu).
  unknown,
}

/// Raison d'une impossibilité de joindre le serveur.
enum NetworkFailure { unreachable, timeout }

/// Coupure réseau ou délai dépassé : aucune réponse du serveur.
///
/// L'action peut être renvoyée avec la même `Idempotency-Key`. Le message ne
/// reprend jamais le texte de l'exception d'origine (il peut contenir
/// l'adresse demandée).
class NetworkUnavailable implements Exception {
  const NetworkUnavailable(this.reason);

  final NetworkFailure reason;

  @override
  String toString() => 'NetworkUnavailable(${reason.name})';
}

/// Erreur renvoyée par le cœur, au format Problem Details (RFC 9457) étendu
/// d'un code métier.
///
/// Tolère un code inconnu et un corps qui n'est pas du Problem Details : le
/// classement ([kind]) se rabat alors sur le statut HTTP. `toString` ne
/// reprend ni le détail, ni le corps de la requête, ni aucun en-tête.
class ApiProblem implements Exception {
  const ApiProblem({
    required this.status,
    this.type,
    this.title,
    this.detail,
    this.code,
    this.traceId,
    this.errors = const <ApiFieldError>[],
    this.retryAfter,
    this.replayed = false,
    this.body,
  });

  /// Construit l'erreur depuis la réponse : statut, en-têtes (clés en
  /// minuscules) et corps déjà décodé (`null` si absent ou illisible).
  factory ApiProblem.fromResponse({
    required int status,
    required Map<String, String> headers,
    Object? body,
    DateTime Function()? now,
  }) {
    final Map<String, Object?>? map = body is Map<String, Object?> ? body : null;
    String? text(String key) {
      final Object? value = map?[key];
      return value is String && value.isNotEmpty ? value : null;
    }

    final Object? rawErrors = map?['errors'];
    final List<ApiFieldError> errors = <ApiFieldError>[
      if (rawErrors is List<Object?>)
        for (final Object? item in rawErrors)
          if (item is Map<String, Object?> && item['field'] is String && item['message'] is String)
            ApiFieldError(field: item['field']! as String, message: item['message']! as String),
    ];
    return ApiProblem(
      status: status,
      type: text('type'),
      title: text('title'),
      detail: text('detail'),
      code: text('code'),
      traceId: text('traceId'),
      errors: errors,
      retryAfter: parseRetryAfter(headers['retry-after'], now: now),
      replayed: headers['idempotent-replayed']?.toLowerCase() == 'true',
      body: map,
    );
  }

  /// Statut HTTP de la réponse (et non celui du corps).
  final int status;
  final String? type;
  final String? title;
  final String? detail;

  /// Code métier stable (`ErrorCode` du contrat), éventuellement inconnu de
  /// cette version de l'app.
  final String? code;
  final String? traceId;

  /// Erreurs de validation par champ.
  final List<ApiFieldError> errors;

  /// Délai demandé par `Retry-After` (secondes ou date), s'il est présent.
  final Duration? retryAfter;

  /// Vrai si le serveur a rejoué une réponse mémorisée (`Idempotent-Replayed`).
  final bool replayed;

  /// Corps de la réponse quand c'est un objet JSON, `null` sinon. Sert à lire les
  /// membres propres à un refus (par exemple `pendingWaveRides` de `closeShift`,
  /// schéma `ShiftCloseProblem`) que les champs ci-dessus ne reprennent pas.
  /// Jamais journalisé ni repris par `toString`.
  final Map<String, Object?>? body;

  static const String keyInProgress = 'IDEMPOTENCY_REQUEST_IN_PROGRESS';
  static const String keyReused = 'IDEMPOTENCY_KEY_REUSED';
  static const String keyMissing = 'IDEMPOTENCY_KEY_MISSING';

  /// Compte désactivé (`403 ACCOUNT_DISABLED`).
  static const String accountDisabled = 'ACCOUNT_DISABLED';

  /// Téléphone (tablette) révoqué (`403 TABLET_REVOKED`).
  static const String tabletRevoked = 'TABLET_REVOKED';

  /// Téléphone non reconnu comme tablette de la flotte (`403 TABLET_IDENTITY_REQUIRED`).
  static const String tabletIdentityRequired = 'TABLET_IDENTITY_REQUIRED';

  /// Vrai pour `403 ACCOUNT_DISABLED`, `403 TABLET_REVOKED` et `403 TABLET_IDENTITY_REQUIRED` :
  /// le refus vise le compte ou le téléphone, pas l'action. Le cœur le rend avant de lire la clé
  /// `Idempotency-Key` et ne le mémorise jamais (contrat, section « Sécurité et
  /// rôles ») : l'action n'a pas été jugée et ne doit pas être supprimée de la file
  /// (ADR 0014, point 7). Les autres `403` (`FORBIDDEN`) ne sont pas concernés.
  bool get isAccessRefusal =>
      status == 403 && (code == accountDisabled || code == tabletRevoked || code == tabletIdentityRequired);

  /// Classement pour l'interface, d'après le contrat (section « Idempotence »)
  /// puis le statut :
  ///
  /// - 401 : authentification requise ;
  /// - 409 `IDEMPOTENCY_REQUEST_IN_PROGRESS` : plus tard, même clé ;
  /// - 422 `IDEMPOTENCY_KEY_REUSED` et 400 `IDEMPOTENCY_KEY_MISSING` :
  ///   définitives (la clé ou la requête est fausse, un renvoi ne change rien) ;
  /// - 429 : après `Retry-After`, même clé (jamais mémorisée côté serveur) ;
  /// - 5xx : maintenant, même clé (jamais mémorisée côté serveur) ;
  /// - autres 400 et 422 : à corriger par l'utilisateur ;
  /// - autres 4xx : définitives ; statut hors 400 à 599 : inconnue.
  ApiErrorKind get kind {
    if (code == keyInProgress && status == 409) return ApiErrorKind.retryAfter;
    if (code == keyReused || code == keyMissing) return ApiErrorKind.definitive;
    if (status == 401) return ApiErrorKind.authRequired;
    if (status == 429) return ApiErrorKind.retryAfter;
    if (status >= 500 && status <= 599) return ApiErrorKind.retryNow;
    if (status == 400 || status == 422) return ApiErrorKind.userFixable;
    if (status >= 400 && status <= 499) return ApiErrorKind.definitive;
    return ApiErrorKind.unknown;
  }

  /// Vrai si l'action peut être renvoyée avec la même `Idempotency-Key`.
  bool get canRetryWithSameKey =>
      kind == ApiErrorKind.retryNow || kind == ApiErrorKind.retryAfter;

  @override
  String toString() =>
      'ApiProblem(status: $status, code: ${code ?? '-'}, traceId: ${traceId ?? '-'})';
}

/// Lit `Retry-After` : un nombre entier de secondes ou une date HTTP.
/// Renvoie `null` si l'en-tête manque ou n'est pas lisible ; une date passée
/// donne [Duration.zero].
Duration? parseRetryAfter(String? value, {DateTime Function()? now}) {
  if (value == null) return null;
  final String text = value.trim();
  if (text.isEmpty) return null;
  final int? seconds = int.tryParse(text);
  if (seconds != null) return seconds < 0 ? null : Duration(seconds: seconds);
  try {
    final Duration delay = HttpDate.parse(text).difference((now ?? DateTime.now)().toUtc());
    return delay.isNegative ? Duration.zero : delay;
  } on Exception {
    return null;
  }
}
