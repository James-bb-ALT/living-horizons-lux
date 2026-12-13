## 1.1.1 • 13/12/2026

- Aplica o ajuste RGB depois que o Living Horizons devolve o shader de terreno ao Embeddium. Evita depender da iluminação de emergência de curto alcance.
- Renderiza de uma a seis camadas nos cinco estilos de nuvem. Blocky Voxel e Rounded mantêm o mesmo estilo em todas as alturas.
- Separa as faixas baixas, médias e altas e ajusta a resposta da densidade e da qualidade ao estilo selecionado.

Forge 1.20.1. Substitua o JAR anterior com o jogo fechado. A configuração existente é preservada.

Verificação com 36 testes Gradle e testes OpenGL na RTX 3080. O shader de terreno manteve a mesma cor entre 1 e 32 blocos no teste isolado. Os shaders do Embeddium 0.3.31 compilaram em três variantes. A validação visual na partida ainda está pendente.
