declare module 'bidi-js' {
  type Levels = { levels: Uint8Array };
  export default function bidi(): {
    getEmbeddingLevels(value: string): Levels;
    getReorderedString(value: string, levels: Levels): string;
  };
}
