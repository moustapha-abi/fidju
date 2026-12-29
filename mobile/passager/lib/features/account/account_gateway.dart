import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/api_providers.dart';

/// Code du refus « course en cours » (`409`).
const String deletionRideInProgressCode = 'ACCOUNT_DELETION_RIDE_IN_PROGRESS';

/// Code du refus « course non payée » (`409`).
const String deletionRideUnpaidCode = 'ACCOUNT_DELETION_RIDE_UNPAID';

/// Code « suppression déjà demandée » (`409`) : sous une autre clé ou au back-office.
const String deletionInProgressCode = 'ACCOUNT_DELETION_IN_PROGRESS';

/// `AccountDeletionTerms` du contrat. `null` : durée non réglée (ou pas lue). L'app n'en invente
/// aucune.
class DeletionTerms {
  const DeletionTerms({this.processingDelayDays, this.retentionMonths});

  final int? processingDelayDays;
  final int? retentionMonths;

  bool get isEmpty => processingDelayDays == null && retentionMonths == null;
}

/// Réponse à `requestMyAccountDeletion`.
sealed class DeletionResult {
  const DeletionResult();
}

/// `202`, premier ou rejoué : le compte est fermé. [delayDays] vient de l'échéance
/// (`erasureDueAt`), `null` si le délai n'est pas réglé.
final class DeletionAccepted extends DeletionResult {
  const DeletionAccepted({this.delayDays});

  final int? delayDays;
}

/// `409 ACCOUNT_DELETION_RIDE_IN_PROGRESS` ou `..._UNPAID` : rien n'est enregistré.
final class DeletionRefusedForRide extends DeletionResult {
  const DeletionRefusedForRide({required this.unpaid});

  final bool unpaid;
}

/// `409 ACCOUNT_DELETION_IN_PROGRESS` ou `403 ACCOUNT_DISABLED` : le compte est déjà fermé.
final class DeletionAlreadyRequested extends DeletionResult {
  const DeletionAlreadyRequested();
}

/// Le serveur a répondu que rien n'est enregistré (autre refus, `429`, `5xx`), ou la demande
/// n'est pas partie. [keyKept] : le renvoi garde la même clé.
final class DeletionFailed extends DeletionResult {
  const DeletionFailed({required this.keyKept});

  final bool keyKept;
}

/// Pas de réponse utilisable : la demande a pu aboutir. Le renvoi, avec la même clé, le dira.
final class DeletionUnconfirmed extends DeletionResult {
  const DeletionUnconfirmed();
}

/// Accès de l'écran « Compte » au cœur. Remplaçable en test ([accountGatewayProvider]).
abstract interface class AccountGateway {
  /// Numéro du compte connecté ; `null` s'il ne peut pas être lu.
  Future<String?> phoneNumber();

  /// Durées affichées avant la confirmation ; vides si elles ne peuvent pas être lues.
  Future<DeletionTerms> terms();

  /// Demande la suppression, en appel direct et jamais en file locale. Ne lève pas.
  Future<DeletionResult> requestDeletion({required String idempotencyKey});
}

/// [AccountGateway] d'après le contrat (`getMyProfile`, `getAccountDeletionTerms`,
/// `requestMyAccountDeletion`). Rien n'est écrit sur l'appareil ni journalisé.
class ApiAccountGateway implements AccountGateway {
  const ApiAccountGateway(this.client, {this.runner});

  final ApiClient client;

  /// Renouvellement des jetons sur `401` : l'appel est rejoué tel quel, avec la même clé.
  final SessionRequestRunner? runner;

  Future<ApiResponse> _run(Future<ApiResponse> Function() send) {
    final SessionRequestRunner? runner = this.runner;
    return runner != null ? runner.run(send) : send();
  }

  Future<Map<String, Object?>?> _read(ApiOperation operation) async {
    try {
      final ApiResponse response = await _run(() => client.get(operation.path));
      final Object? json = response.json;
      return response.status == 200 && json is Map<String, Object?> ? json : null;
    } on Object {
      return null;
    }
  }

  @override
  Future<String?> phoneNumber() async {
    final Object? number = (await _read(ApiOperation.getMyProfile))?['phoneNumber'];
    return number is String && number.isNotEmpty ? number : null;
  }

  @override
  Future<DeletionTerms> terms() async {
    final Map<String, Object?>? json = await _read(ApiOperation.getAccountDeletionTerms);
    int? read(String field, int minimum) {
      final Object? value = json?[field];
      return value is int && value >= minimum ? value : null;
    }

    return DeletionTerms(
      processingDelayDays: read('processingDelayDays', 0),
      retentionMonths: read('accountingRecordsRetentionMonths', 1),
    );
  }

  @override
  Future<DeletionResult> requestDeletion({required String idempotencyKey}) async {
    final ApiResponse response;
    try {
      response = await _run(
        () => client.post(
          ApiOperation.requestMyAccountDeletion.path,
          idempotencyKey: idempotencyKey,
        ),
      );
    } on NetworkUnavailable {
      return const DeletionUnconfirmed();
    } on SessionChanged {
      // Levée avant le départ de la requête : rien n'a été envoyé sous cette session.
      return const DeletionFailed(keyKept: true);
    } on ApiProblem catch (problem) {
      return _refusal(problem);
    } on Object {
      return const DeletionUnconfirmed();
    }
    // Seul `202` dit que le compte est fermé.
    if (response.status != 202) return const DeletionUnconfirmed();
    return DeletionAccepted(delayDays: _delayDays(response.json));
  }

  static DeletionResult _refusal(ApiProblem problem) {
    // Compte désactivé, premier envoi compris : le compte est fermé, sans confirmation à montrer.
    if (problem.status == 403 && problem.code == ApiProblem.accountDisabled) {
      return const DeletionAlreadyRequested();
    }
    if (problem.status == 409) {
      switch (problem.code) {
        case deletionRideInProgressCode:
          return const DeletionRefusedForRide(unpaid: false);
        case deletionRideUnpaidCode:
          return const DeletionRefusedForRide(unpaid: true);
        case deletionInProgressCode:
          return const DeletionAlreadyRequested();
        case ApiProblem.keyInProgress:
          return const DeletionUnconfirmed();
      }
    }
    // Redirection ou délai d'attente : le cœur a pu recevoir et traiter la demande.
    if (problem.status == 408 || (problem.status >= 300 && problem.status <= 399)) {
      return const DeletionUnconfirmed();
    }
    // `5xx` et `429` : rien d'enregistré (contrat), jamais mémorisés.
    return DeletionFailed(keyKept: problem.status == 429 || problem.status >= 500);
  }

  /// Délai en jours entre la demande et l'échéance d'effacement, arrondi au jour supérieur.
  static int? _delayDays(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? requested = json['requestedAt'];
    final Object? due = json['erasureDueAt'];
    if (requested is! String || due is! String) return null;
    final DateTime? from = DateTime.tryParse(requested);
    final DateTime? to = DateTime.tryParse(due);
    if (from == null || to == null || !to.isAfter(from)) return null;
    return (to.difference(from).inSeconds / Duration.secondsPerDay).ceil();
  }
}

/// Accès au cœur de l'écran « Compte ». Les tests remplacent ce provider par un faux.
final Provider<AccountGateway> accountGatewayProvider = Provider<AccountGateway>(
  (Ref ref) => ApiAccountGateway(
    ref.watch(apiClientProvider),
    runner: ref.watch(sessionRequestRunnerProvider),
  ),
);
