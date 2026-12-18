export interface FuiteDeFichier {
  fichier: string;
  jwt: number;
  numeros: number;
  cle: number;
  sms: number;
  codes: number;
  jetons: number;
}
export interface FichierIncomplet {
  fichier: string;
  raisons: string[];
}
export interface SecretsExacts {
  codes: string[];
  jetons: string[];
}
export interface OptionsControle {
  supprimer?: boolean;
  budget?: number;
  secrets?: SecretsExacts;
}
export function controler(cibles: string[], options?: OptionsControle): FuiteDeFichier[];
export function controlerComplet(
  cibles: string[],
  options?: OptionsControle,
): { fuites: FuiteDeFichier[]; incomplets: FichierIncomplet[] };
export function chercherDansContenu(
  contenu: Buffer,
  profondeur: number,
  budget: { octets: number; max?: number; raisons?: Set<string>; secrets?: SecretsExacts },
): { jwt: number; numeros: number; cle: number; sms: number; codes: number; jetons: number };
export function entreesZip(buf: Buffer, incomplet?: (raison: string) => void): Buffer[];
export function lireSecrets(chemin: string): {
  present: boolean;
  debut: boolean;
  codes: string[];
  jetons: string[];
  erreur: string | undefined;
};
