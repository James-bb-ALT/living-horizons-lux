# Living Horizons: Lux (`livinghorizons_lux`)

Addon client-side para **Minecraft 1.20.1 (Forge)** que expande o **Living Horizons** mantendo 100% de suas features nativas (névoa por bioma, feixes de luz, névoa de solo, vento/plantas balançando, vida ambiente, chuva inclinada, céu noturno e color grading) enquanto adiciona:

1. **Sombras em Cascata GPU (CSM) + Sombras de Entidades**:
   - Duas cascatas ortográficas (próxima e distante) renderizadas diretamente dos buffers de chunk do **Embeddium 0.3.31** com *texel snapping*, *receiver-plane depth gradient bias* e PCF 2x2 / 4-tap, substituindo o volume voxel pesado do Living Horizons sem sacrificar nenhum dos outros efeitos dele.
2. **Iluminação Colorida RGB por Bloco**:
   - Propagação RGB de 12 bits na GPU com Embeddium e OpenGL 4.3 com filtros de vidro colorido, detecção automática para blocos emissores de mods e equilíbrio automático com o `warmLight` do Living Horizons.
3. **Shine & Pós-Processamento Seletivo**:
   - Bloom seletivo em pirâmide de 5 níveis com atenuação por distância (respeitando o horizonte do **Distant Horizons 3.3.3**), *Sun Rim Lighting* opcional e *RGSS 4-tap Texture AA*.
4. **Performance & Frame Generation (LSR + FrameGen)**:
   - **LSR (Spatial Resolution Scaling)**: escala de resolução interna com nitidez adaptativa e proteção automática (`DH-Guard`) quando o Distant Horizons está ativo para evitar recorte de LODs.
   - **FrameGen (experimental, desligado por padrão)**: `OPTICAL_FLOW_2X` usa o movimento estimado nas imagens reais consecutivas e pode acompanhar entidades quando o fluxo é confiável; `DEPTH_CAMERA_2X` usa profundidade geométrica e movimento da câmera, sem vetores individuais de entidades. Ambos mantêm a renderização real e tentam entregar um intermediário no VSync.
   - Para ativar, use **F8 → Experimental**, tela cheia a 90 Hz ou mais, VSync ligado e FPS máximo do jogo na taxa do monitor ou ilimitado. Desligue o upscale do Lux e shader packs externos; use gráficos Rápidos ou Bonitos, não Fabulosos. Com Distant Horizons renderizando, só o modo óptico fica disponível; a compatibilidade visual precisa ser validada no jogo. O F3 separa quadros reais e gerados e mostra o motivo de espera. Se não houver tempo para um intermediário, só o quadro real é apresentado. Dois swaps síncronos podem aumentar a latência; 2x é uma oportunidade, não um ganho garantido. Teste de shader sem abrir o jogo: `python tools/framegen_smoke.py` (Mesa + EGL).

## Compatibilidade Verificada (Modpack Optimized FPS)
- **Embeddium 0.3.31**, **Living Horizons 1.12.0**, **Distant Horizons 3.3.3**
- **Fauna Engine 1.3**, **Do A Barrel Roll**, **CameraOverhaul** (captura direta de `PoseStack` + detecção 3D de roll + exclusão de entidades Transform-Feedback no pass de sombras)
- **TimescaleLib**, **KnightLib**, **Diorama**, **Weatherglass** (sem `@Redirect` em `GameRenderer`/`LevelRenderer.renderLevel`)
- **ImmediatelyFast**, **GPUTape**, **BadOptimizations**, **Dynamic FPS** (`GlStateGuard` completo com VAO/scissor/texture units e limpeza segura na render thread)

## Uso
- Instale junto com **Living Horizons 1.12.0+ (1.20.1 Forge)** e **Embeddium 0.3.31+** (compatível com **Distant Horizons**).
- Pressione **`F8`** no jogo (ou abra pelo botão *Config* na tela de Mods) para ajustar cascatas, saturação RGB, bloom, LSR, FrameGen ou escolher um preset (`VANILLA_PLUS`, `BALANCED`, `CINEMATIC`, `LOW_END_FRAMEGEN`).

### Iluminação colorida: funcionamento e teste
- **Blocos colocados com Embeddium** usam um volume de 96 × 48 × 96. A CPU lê emissões, opacidade e filtros em segundo plano. Com `gpuComputeLightingEnabled`, a GPU propaga RGB em 14 etapas por atualização. Sem suporte a compute, o cálculo usa a CPU.
- **Itens e entidades** usam o renderizador de terreno para a luz da mão local e o passe dinâmico para outras fontes. O passe mantém a alternativa de tela até confirmar os vínculos do terreno no quadro atual.
- **Distância** com Embeddium 0.3.31 a cor estática acompanha o terreno no volume local. A luz perde força com a distância à fonte. A borda do volume também suaviza a cor.
- **Diagnóstico** no `latest.log` registra `Lux RGB volume uploaded via GPU compute` ou `via CPU` e `Lux RGB volume bound to Embeddium terrain` na primeira utilização.
- **Teste isolado** com Python e ModernGL em contexto OpenGL 4.3 disponível via `python tools/light_volume_smoke.py`. Inclui parede, filtro, transição entre fatias, remoção e teste do fragmento de terreno.
- **Oculus/Iris com shader pack ativo:** o pass dinâmico é mantido desligado para não interferir nos alvos de render do shader. Com Embeddium, `shaderPackStaticColoredLight: true` no JSON do Lux permite testar a cor estática. Isso só funciona nos packs que leem o RGB dos vértices de terreno; não é garantia de suporte do pack nem ilumina os LODs do Distant Horizons.
- Para validar num mundo de teste, use pedra clara, uma tocha comum, uma tocha das almas e vidro colorido. Confira colocar/remover a tocha, abrir/fechar uma parede, recarregar chunks e desligar/reativar a opção no mesmo mundo. Repita no renderer vanilla e no Embeddium. Compare o tempo por quadro (mediana e p95, mesma câmera e resolução), primeiro com dezenas de fontes estáticas e depois com luzes na mão/entidades. Não compare FPS de cenas diferentes.

## Compilação
```powershell
$env:JAVA_HOME = "<caminho-para-jdk-17>"
.\gradlew.bat clean test build --no-daemon
```
O JAR final é gerado em `build/libs/livinghorizons_lux-1.1.4-1.20.1.jar`.

### Camadas de nuvens • Lux 1.1.2

A velocidade de cada camada, em blocos por segundo de jogo, é `0.28 × cloudSpeed / (1 + 0.8 × índice)`, começando no índice zero. Com três camadas e velocidade de 100%, a base percorre 0,28 bloco/s, a camada média 0,16 e a alta 0,11. O controle **Velocidade das Nuvens** aparece na aba de nuvens quando há espaço para duas colunas e a linha adicional. Também é possível ajustar `cloudSpeed` de 0 a 3 no JSON com o jogo fechado. Zero congela o movimento.

O sombreado das faces é contínuo entre voxels nos estilos Blocky Voxel e Blocky Rounded. O contorno externo continua em blocos.

O controle de camadas distribui de uma a seis nuvens sobrepostas por altitude. Com seis camadas, cada faixa de altura controla duas. Desligar uma faixa oculta suas camadas. A densidade global e a de cada faixa regulam a opacidade. A qualidade ajusta os detalhes dos cirrus, a amostragem do volume ou o sombreamento dos blocos, conforme o estilo escolhido.

Blocky Voxel e Blocky Rounded usam a mesma grade de 18 blocos e um volume contínuo por camada, sem misturar cirrus. Rounded curva apenas a junção das faces externas com o topo e a base. A altura inicial é Y=272. Perfis existentes mantêm a altura definida em `cloudHeight`.

### Atmosfera com Distant Horizons (sem shaderpack)

Na aba **Compatibilidade**:

- **Atmosfera no DH** acerta a névoa nativa do DH com os parâmetros do Living Horizons a cada frame. Não grava alterações na configuração do DH.
- **Profundidade da atmosfera DH** estende a perspectiva aérea do WorldLight e a névoa de bioma do Lux ao terreno distante. A profundidade do DH permite calcular a altura e a distância de cada ponto sem duplicar a névoa baixa nativa. O Lux nunca cancela o fog nativo: ajusta seus parâmetros no frame e deixa céu e terreno próximo sob controle do Living Horizons. Sem shader ou profundidade compatível, a aproximação via DH continua disponível.

A integração não se aplica a shaderpacks externos, câmera na água/lava, efeitos de visão, frames sintéticos, modo panorâmico ou dimensões sem skylight. Usa apenas os passes existentes; não redesenha chunks nem requer DH Turbo. O caminho de profundidade reconhece o layout do WorldLight 1.14.2 e 1.14.3; layouts diferentes só recebem o fallback quando a API de atmosfera estiver disponível.

**Verificação visual recomendada:** no Forge 1.20.1 com DH 3.3.3 e 3.4.1, faça capturas na borda dos chunks em pântano ao amanhecer e com chuva. Repita após mudar FOV/zoom, redimensionar a janela, trocar de mundo e reativar um shaderpack. Compare atmosfera desligada, apenas fog sincronizado e profundidade ativada. Confira que água, céu, HUD e objetos à frente não viram LOD e que a névoa não duplica.

### Regressão visual: câmera, água e luz colorida

1. Sem shaderpack, use Forge 1.20.1 e Living Horizons 1.14.3. Segure uma tocha das almas junto a uma parede clara: a parede deve receber RGB com a mão visível e escondida, sem alterar o HUD. Coloque e retire a tocha e repita após trocar de dimensão.
2. Compare um lago iluminado com uma caverna totalmente submersa sem entrada de sol. No caminho GPU, a projeção é limitada à coluna de água aberta e conectada; o caminho original do Living Horizons usa uma proteção conservadora para a câmera submersa. Confira também o movimento da animação e uma transição lago → caverna com a mesma exposição.
3. Repita com DH 3.3.3 e 3.4.1: a névoa nativa não deve sumir com resize, reload de recursos ou alternância do overlay. O F3 indica `FG:DH-Guard` quando solicitado enquanto DH está ativo. Retomar o FrameGen após desligar o renderizador do DH exige gerar novo histórico.
4. Para comparar performance, use o mesmo mundo, câmera e resolução. Meça tempo de quadro (mediana e p95), com uma luz móvel fora da tela, uma luz perto e várias sobrepostas. O orçamento é regional: pode usar a tela inteira para luz que cruza o plano próximo, por segurança. Não se espera iluminação RGB ou sombras CSM nos LODs.

### Partículas por bioma

Em **F8 → Biomas**, ligue/desligue a camada extra e regule a densidade de 0 a 200%. O Lux
amostra posições próximas em chunks carregados. Ele escolhe o efeito pelo bioma da posição
amostrada, não pelo centro da câmera: a transição entre dois biomas não precisa trocar tudo de uma vez.
Há perfis para campos, campos floridos, florestas, outono, selvas, brejos, areia, neve, montanhas,
áreas vulcânicas, margens, água e cavernas. A seleção combina nomes, tags e clima; não requer os
outros mods e funciona também com biomas adicionados por datapack no servidor.

Exemplos: pólen rosado em Sakura Grove (Terralith), partículas cor de folha no Autumnal Maple Forest
(Regions Unexplored), esporos em Bioshroom Caves e clarões discretos em brejos à noite. O Lux
preserva as partículas originais e diminui a contribuição extra nos biomas que já definem
um efeito ambiente. Com Partículas Reduzidas a camada cai pela metade, e com Mínimas é desligada.
Não há passe de tela extra, alteração de bioma ou partículas sobre o terreno que existe apenas como LOD.

### Névoa e LODs • Lux 1.1.3

- Atualiza a profundidade dos LODs na composição do Distant Horizons para aplicar a névoa do bioma também sobre o terreno distante e a água.
- Quando o DH está ativo sem profundidade disponível, reduz gradualmente a névoa local antes da borda dos chunks.
- Inclui testes de GPU para densidade normal e de bioma frio, com profundidade direta, invertida e indisponível.

### Luz na mão • Lux 1.1.4

- Corrige a perda de contraste ao aproximar uma tocha do terreno no Embeddium. A luz na mão usa a cor da textura, a tonalidade do bioma e a oclusão ambiente antes da iluminação do jogo.
- Preserva o alcance da luz na mão, a propagação de luz dos blocos colocados e a aplicação das sombras e da névoa.
- Inclui verificações na GPU para tons claros, pretos, distância e luz colorida.
