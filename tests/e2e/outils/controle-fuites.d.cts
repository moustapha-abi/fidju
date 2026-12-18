export interface FuiteDeFichier {
  fichier: string;
  jwt: number;
  numeros: number;
}
export function controler(cibles: string[], options?: { supprimer?: boolean }): FuiteDeFichier[];
export function chercherDansContenu(
  contenu: Buffer,
  profondeur: number,
  budget: { octets: number },
): { jwt: number; numeros: number };
export function entreesZip(buf: Buffer): Buffer[];
