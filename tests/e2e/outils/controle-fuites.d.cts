export interface FuiteDeFichier {
  fichier: string;
  jwt: number;
  numeros: number;
}
export interface FichierIncomplet {
  fichier: string;
  raisons: string[];
}
export function controler(cibles: string[], options?: { supprimer?: boolean; budget?: number }): FuiteDeFichier[];
export function controlerComplet(
  cibles: string[],
  options?: { supprimer?: boolean; budget?: number },
): { fuites: FuiteDeFichier[]; incomplets: FichierIncomplet[] };
export function chercherDansContenu(
  contenu: Buffer,
  profondeur: number,
  budget: { octets: number; max?: number; raisons?: Set<string> },
): { jwt: number; numeros: number };
export function entreesZip(buf: Buffer, incomplet?: (raison: string) => void): Buffer[];
