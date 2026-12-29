import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import { attendreJusqua } from './attente';
import { masquerNumero } from '../donnees/numeros-fictifs';

/**
 * Bouchon local de l'API de LAfricaMobile, pour récupérer le code de connexion d'un passager sans modifier le cœur
 * (L1-ACC-01, #671).
 *
 * Pourquoi un bouchon : le cœur ne garde le code qu'en empreinte et ne le journalise jamais (ADR 0031, 0076) ; le faux
 * fournisseur SMS (`fake`) n'envoie rien. L'adaptateur réel (`fidju.notification.sms.provider=lafricamobile`) fait un
 * `POST` JSON `{accountid, password, sender, text, to}` sur l'adresse configurée (`backend/README.md`, « Adaptateur
 * LAfricaMobile ») ; `http://` y est admis dans le seul profil `dev`. On le pointe donc vers ce serveur, qui lit le code
 * dans le texte du SMS, comme le ferait le téléphone du passager.
 *
 * Garde-fous : le bouchon n'écoute que `127.0.0.1` ; il refuse (401) des identifiants autres que les valeurs factices
 * convenues avec le workflow, ce qui prouve aussi que le cœur envoie ce que l'API attend ; les mots de passe, les codes
 * et les numéros complets ne sont jamais écrits ni joints en preuve (`resume` ne donne que des numéros masqués et des
 * nombres). Aucun appel au vrai LAfricaMobile : ce fichier n'ouvre aucune connexion sortante.
 */

/** Identifiants factices partagés avec le workflow : le cœur les envoie, le bouchon les vérifie. */
export const IDENTIFIANTS_SMS_FACTICES = {
  accountid: 'compte-factice-e2e',
  password: 'mot-de-passe-factice-e2e',
  sender: 'Fidju',
} as const;

/** Texte du SMS du code (`LoginCodeSms.TEMPLATE` du cœur) : le code est le seul nombre après « Votre code FIDJU : ». */
const MOTIF_CODE = /^Votre code FIDJU : ([0-9]{4,8})\. Ne le donnez a personne\.$/;

/** Corps maximal lu : un SMS de code fait moins de 300 octets. */
const TAILLE_MAX = 4096;

/** Extrait le code d'un texte de SMS de code de connexion, ou `undefined` si ce n'en est pas un. */
export function codeDuTexte(texte: string): string | undefined {
  return MOTIF_CODE.exec(texte)?.[1];
}

/** Ce que le bouchon a refusé : un compteur par raison, jamais le contenu. */
export interface Refus {
  identifiants: number;
  corps: number;
  methode: number;
}

export class FauxLAfricaMobile {
  private readonly serveur: Server;
  private readonly recus = new Map<string, string[]>();
  private readonly autres = new Map<string, string[]>();
  private numeroDEnvoi = 1_000_000;
  readonly refus: Refus = { identifiants: 0, corps: 0, methode: 0 };

  private constructor(
    private readonly port: number,
    private readonly surCode?: (code: string) => void,
  ) {
    this.serveur = createServer((requete, reponse) => {
      void this.traiter(requete, reponse);
    });
  }

  /**
   * Démarre le bouchon sur `127.0.0.1:port` (port 0 : un port libre, pour les tests des utilitaires). `surCode` est
   * appelé avec chaque code reçu, dès sa réception (le scénario l'écrit dans son fichier des secrets).
   */
  static async demarrer(port: number, surCode?: (code: string) => void): Promise<FauxLAfricaMobile> {
    const faux = new FauxLAfricaMobile(port, surCode);
    await new Promise<void>((resolve, reject) => {
      faux.serveur.once('error', reject);
      faux.serveur.listen(port, '127.0.0.1', () => {
        faux.serveur.off('error', reject);
        resolve();
      });
    });
    return faux;
  }

  /** Port réellement écouté. */
  get portEcoute(): number {
    return (this.serveur.address() as AddressInfo).port;
  }

  async arreter(): Promise<void> {
    await new Promise<void>((resolve) => {
      this.serveur.closeAllConnections();
      this.serveur.close(() => resolve());
    });
  }

  /** Codes reçus pour ce numéro, du plus ancien au plus récent. */
  codesRecus(numero: string): readonly string[] {
    return this.recus.get(numero) ?? [];
  }

  /** Textes des autres SMS (course, escalade) reçus pour ce numéro, du plus ancien au plus récent. */
  messagesRecus(numero: string): readonly string[] {
    return this.autres.get(numero) ?? [];
  }

  /** Nombre de SMS autres que de code reçus, tous destinataires confondus : pour constater qu'aucun n'est parti. */
  nombreAutresMessages(): number {
    return [...this.autres.values()].reduce((total, textes) => total + textes.length, 0);
  }

  /**
   * Attend au moins `nombre` SMS autres que de code pour ce numéro et rend leurs textes. L'envoi du cœur est
   * asynchrone. Le message d'échec ne cite pas le numéro complet.
   */
  async attendreMessages(numero: string, nombre: number, delaiMs = 20_000): Promise<readonly string[]> {
    try {
      return await attendreJusqua(
        `${nombre} SMS pour ${masquerNumero(numero)}`,
        () => (this.messagesRecus(numero).length >= nombre ? this.messagesRecus(numero) : undefined),
        { delaiMs, intervalleMs: 100 },
      );
    } catch {
      throw new Error(
        `${this.messagesRecus(numero).length} SMS reçu(s) au lieu de ${nombre} pour ${masquerNumero(numero)} en ${delaiMs} ms. ` +
          "Le cœur est-il lancé avec FIDJU_NOTIFICATION_SMS_PROVIDER=lafricamobile, l'adresse du bouchon, les identifiants " +
          `factices et ce numéro dans FIDJU_NOTIFICATION_SMS_ALLOWED_NUMBERS (README du dossier, section 6.16) ? Refus du bouchon : ${JSON.stringify(this.refus)}.`,
      );
    }
  }

  /**
   * Attend le code d'un SMS arrivé pour ce numéro après `dejaVus` codes. L'envoi du cœur est asynchrone (ADR 0076) :
   * la réponse de `requestOtp` précède le SMS. Le message d'échec ne cite ni numéro complet ni code.
   */
  async attendreCode(numero: string, dejaVus: number, delaiMs = 20_000): Promise<string> {
    try {
      return await attendreJusqua(
        `un SMS de code pour ${masquerNumero(numero)}`,
        () => this.codesRecus(numero)[dejaVus],
        { delaiMs, intervalleMs: 100 },
      );
    } catch {
      throw new Error(
        `Aucun SMS de code reçu par le bouchon pour ${masquerNumero(numero)} en ${delaiMs} ms. Le cœur est-il lancé avec ` +
          "FIDJU_NOTIFICATION_SMS_PROVIDER=lafricamobile, l'adresse du bouchon, les identifiants factices et ce numéro dans " +
          `FIDJU_NOTIFICATION_SMS_ALLOWED_NUMBERS (README du dossier, section 6.16) ? Refus du bouchon : ${JSON.stringify(this.refus)}.`,
      );
    }
  }

  /** Résumé sans secret, joint en preuve : numéros masqués, nombres de SMS et longueur des codes. */
  resume(): Array<{ numero: string; sms: number; longueursDesCodes: number[] }> {
    return [...this.recus.entries()].map(([numero, codes]) => ({
      numero: masquerNumero(numero),
      sms: codes.length,
      longueursDesCodes: codes.map((code) => code.length),
    }));
  }

  private async traiter(requete: IncomingMessage, reponse: ServerResponse): Promise<void> {
    const repondre = (statut: number, corps: string): void => {
      reponse.writeHead(statut, { 'Content-Type': 'text/plain; charset=utf-8', 'Content-Length': Buffer.byteLength(corps) });
      reponse.end(corps);
    };
    if (requete.method !== 'POST') {
      this.refus.methode++;
      repondre(405, 'POST attendu');
      return;
    }
    const morceaux: Buffer[] = [];
    let taille = 0;
    for await (const morceau of requete) {
      const lu = morceau as Buffer;
      taille += lu.length;
      if (taille > TAILLE_MAX) {
        this.refus.corps++;
        repondre(413, 'corps trop long');
        return;
      }
      morceaux.push(lu);
    }
    let charge: unknown;
    try {
      charge = JSON.parse(Buffer.concat(morceaux).toString('utf8'));
    } catch {
      this.refus.corps++;
      repondre(400, 'JSON attendu');
      return;
    }
    const champs = (typeof charge === 'object' && charge !== null && !Array.isArray(charge) ? charge : {}) as Record<
      string,
      unknown
    >;
    if (
      Object.keys(champs).sort().join(',') !== 'accountid,password,sender,text,to' ||
      Object.values(champs).some((valeur) => typeof valeur !== 'string')
    ) {
      this.refus.corps++;
      repondre(400, 'champs accountid, password, sender, text et to attendus');
      return;
    }
    if (
      champs['accountid'] !== IDENTIFIANTS_SMS_FACTICES.accountid ||
      champs['password'] !== IDENTIFIANTS_SMS_FACTICES.password ||
      champs['sender'] !== IDENTIFIANTS_SMS_FACTICES.sender
    ) {
      this.refus.identifiants++;
      repondre(401, 'identifiants refusés');
      return;
    }
    const code = codeDuTexte(champs['text'] as string);
    if (code === undefined) {
      // Un autre SMS (course, escalade) : accepté, comme le ferait le fournisseur, et gardé en mémoire pour les scénarios.
      const destinataire = champs['to'] as string;
      this.autres.set(destinataire, [...this.messagesRecus(destinataire), champs['text'] as string]);
      repondre(200, String(++this.numeroDEnvoi));
      return;
    }
    const numero = champs['to'] as string;
    const liste = this.recus.get(numero) ?? [];
    liste.push(code);
    this.recus.set(numero, liste);
    this.surCode?.(code);
    repondre(200, String(++this.numeroDEnvoi));
  }
}
