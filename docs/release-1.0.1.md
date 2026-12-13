## Living Horizons Lux 1.0.1 • Forge 1.20.1

- Blocky Voxel usa interseções com faces da grade para eliminar faixas de amostragem. Os dois estilos em blocos deixam de desenhar cirrus.
- Blocky Rounded mantém laterais retas e arredonda as bordas superiores e inferiores expostas.
- Novos perfis começam com nuvens a Y=272. Para subir as nuvens em perfis existentes, ajuste `cloudHeight` no JSON.
- A perspectiva aérea do Living Horizons e a névoa do Lux passam a usar a profundidade do Distant Horizons, inclusive em dias sem névoa baixa.

Para instalar, substitua o JAR anterior com o jogo fechado. Para a atmosfera distante, mantenha as duas opções de atmosfera DH ativadas.

Validação com Java 17, testes Gradle, renderização fora do jogo na RTX 3080 e compilação do WorldLight 1.14.2 com o ajuste de profundidade. A transição visual em uma partida ainda precisa de confirmação.
