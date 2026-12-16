# Living Horizons Lux

## 1.1.4 • 16/12/2026

- Corrige a perda de contraste ao aproximar uma tocha do terreno no Embeddium. A luz na mão usa a cor da textura, a tonalidade do bioma e a oclusão ambiente antes da iluminação do jogo.
- Preserva o alcance da luz na mão, a propagação de luz dos blocos colocados e a aplicação das sombras e da névoa.
- Inclui verificações na GPU para tons claros, pretos, distância e luz colorida.

## 1.1.3 • 14/12/2026

- Atualiza a profundidade dos LODs na composição do Distant Horizons para aplicar a névoa do bioma também sobre o terreno distante e a água.
- Quando o DH está ativo sem profundidade disponível, reduz gradualmente a névoa local antes da borda dos chunks.
- Inclui testes de GPU para densidade normal e de bioma frio, com profundidade direta, invertida e indisponível.

## 1.1.2 • 13/12/2026

- Reduz a velocidade das nuvens baixas e torna cada camada mais lenta que a anterior. A mudança de direção do vento afeta apenas o deslocamento novo, sem girar a posição acumulada.
- Remove o quadriculado de sombra nas faces internas dos estilos Blocky Voxel e Rounded, preservando o contorno.
- Expõe o ajuste de velocidade no menu de nuvens quando há espaço disponível. Preserva a configuração existente.

## 1.1.1 • 13/12/2026

- Aplica o ajuste RGB depois que o Living Horizons devolve o shader de terreno ao Embeddium. Evita depender da iluminação de emergência de curto alcance.
- Renderiza de uma a seis camadas nos cinco estilos de nuvem. Blocky Voxel e Rounded mantêm o mesmo estilo em todas as alturas.
- Separa as faixas baixas, médias e altas e ajusta a resposta da densidade e da qualidade ao estilo selecionado.

## 1.1.0 • 13/12/2026

- Corrige a perda de emissores após 8 ms de varredura e a retenção de iluminação antiga durante atualizações frequentes.
- Transfere a propagação de luz RGB para um shader de computação com Embeddium. Mantém a leitura dos blocos na CPU e uma alternativa sem compute.
- Evita a segunda varredura de fontes estáticas quando o terreno já recebeu o volume. Agrupa alterações por tick e ignora atualizações fora do alcance.
- Usa a luz do céu que o Embeddium fornece nos vértices e aplica o controle de intensidade aos blocos.

## 1.0.1 • 13/12/2026

- Blocky Voxel usa interseções com faces da grade para eliminar faixas de amostragem. Os dois estilos em blocos deixam de desenhar cirrus.
- Blocky Rounded mantém laterais retas e arredonda as bordas superiores e inferiores expostas.
- Novos perfis começam com nuvens a Y=272. Para subir as nuvens em perfis existentes, ajuste `cloudHeight` no JSON.
- A perspectiva aérea do Living Horizons e a névoa do Lux passam a usar a profundidade do Distant Horizons, inclusive em dias sem névoa baixa.
