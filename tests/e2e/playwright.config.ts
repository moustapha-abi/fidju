import { defineConfig } from '@playwright/test';

/**
 * Configuration des scénarios de bout en bout FIDJU (L1-QA-01, partie 2).
 *
 * - Aucun navigateur n'est requis : les scénarios appellent l'API REST et le WebSocket STOMP du cœur.
 * - Deux projets : `unitaires` (utilitaires, sans pile ; un faux serveur local suffit) et `scenarios` (pile de
 *   développement démarrée : cœur, Keycloak, base).
 * - Un seul processus à la fois : les scénarios partagent la base de développement et laissent leurs courses annulées.
 * - Preuves : chaque scénario joint JRN-API et TRAMES (voir `outils/fixtures.ts`). Rapports écrits dans
 *   `playwright-report/` (HTML), `test-results/junit.xml` et `test-results/rapport.json`, à garder comme artefacts.
 */
export default defineConfig({
  timeout: 60_000,
  expect: { timeout: 10_000 },
  fullyParallel: false,
  workers: 1,
  retries: 0,
  forbidOnly: !!process.env['CI'],
  outputDir: 'test-results',
  reporter: [
    ['list'],
    ['html', { open: 'never', outputFolder: 'playwright-report' }],
    ['junit', { outputFile: 'test-results/junit.xml' }],
    ['json', { outputFile: 'test-results/rapport.json' }],
  ],
  projects: [
    { name: 'unitaires', testDir: './unitaires', testMatch: '**/*.spec.ts' },
    { name: 'scenarios', testDir: './scenarios', testMatch: '**/*.spec.ts' },
  ],
});
