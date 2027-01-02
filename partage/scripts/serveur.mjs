// Serveur de développement : sert dist/ et le bouchon sur la même origine, comme le frontal.
// Pour le développement et les tests seulement.
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { dirname, extname, join, normalize, sep } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { repondre } from '../bouchon/reponses.js';

const dist = join(dirname(fileURLToPath(import.meta.url)), '..', 'dist');
const TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.webp': 'image/webp',
  '.woff2': 'font/woff2',
  '.txt': 'text/plain; charset=utf-8',
};

export function creerServeur() {
  return createServer(async (requete, reponse) => {
    const { pathname } = new URL(requete.url ?? '/', 'http://localhost');
    const trajet = /^\/api\/v1\/shared-rides\/([^/]+)$/.exec(pathname);
    if (trajet) {
      const { status, corps } = repondre(decodeURIComponent(trajet[1]));
      reponse.writeHead(status, {
        'Content-Type': status === 200 ? 'application/json' : 'application/problem+json',
        'Cache-Control': 'no-store',
      });
      reponse.end(JSON.stringify(corps));
      return;
    }
    const fichier = normalize(join(dist, pathname === '/' ? 'index.html' : pathname));
    try {
      if (!fichier.startsWith(dist + sep)) throw new Error('hors de dist');
      const contenu = await readFile(fichier);
      reponse.writeHead(200, {
        'Content-Type': TYPES[extname(fichier)] ?? 'application/octet-stream',
        'Referrer-Policy': 'no-referrer',
      });
      reponse.end(contenu);
    } catch {
      reponse.writeHead(404).end();
    }
  });
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  creerServeur().listen(4300, '127.0.0.1', () => {
    console.log('http://127.0.0.1:4300/#bouchon-acceptee');
  });
}
