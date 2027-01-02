// Serveur de développement : sert dist/, le bouchon et un fond de carte fictif sur la même origine,
// comme le frontal.
// Pour le développement et les tests seulement.
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { dirname, extname, join, normalize, sep } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { archive } from '../bouchon/fond.js';
import { repondre } from '../bouchon/reponses.js';

const dist = join(dirname(fileURLToPath(import.meta.url)), '..', 'dist');
const TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.webp': 'image/webp',
  '.woff2': 'font/woff2',
  '.txt': 'text/plain; charset=utf-8',
};

const FOND = archive();

/** Sert le fond de carte par plages (Range, 206), comme le service `carte` de la recette. */
function servirFond(requete, reponse) {
  const plage = /^bytes=(\d+)-(\d+)$/.exec(requete.headers.range ?? '');
  const debut = plage ? Number(plage[1]) : 0;
  const morceau = FOND.subarray(debut, plage ? Number(plage[2]) + 1 : FOND.length);
  reponse.writeHead(plage ? 206 : 200, {
    'Content-Type': 'application/vnd.pmtiles',
    'Content-Length': morceau.length,
    ETag: '"bouchon"',
    ...(plage && {
      'Content-Range': `bytes ${debut}-${debut + morceau.length - 1}/${FOND.length}`,
    }),
  });
  reponse.end(morceau);
}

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
    if (pathname === '/carte/ziguinchor.pmtiles') {
      servirFond(requete, reponse);
      return;
    }
    /* Aucun glyphe dans le bouchon : plage vide, comme la recette pour une plage absente. */
    if (pathname.startsWith('/carte/polices/')) {
      reponse.writeHead(200, { 'Content-Type': 'application/x-protobuf' }).end();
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
