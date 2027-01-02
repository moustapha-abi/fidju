import { HttpTestingController } from '@angular/common/http/testing';

/**
 * Lectures du bandeau du support (« Courses », rôle SUPPORT), écartées par les tests d'un autre
 * bloc de la page : le bandeau a sa propre suite (`reconciliation-alerts.spec.ts`).
 */
export function discardSupportAlerts(http: HttpTestingController): void {
  http.match((request) => request.url === '/api/v1/alerts');
}
