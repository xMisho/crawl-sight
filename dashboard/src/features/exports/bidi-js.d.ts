declare module 'bidi-js' {
  type Levels = { levels: Uint8Array };
  export default function bidi(): {
    getEmbeddingLevels(value: string, direction?: 'ltr' | 'rtl'): Levels;
    getMirroredCharacter(value: string): string | null;
    getReorderedString(value: string, levels: Levels): string;
  };
}
