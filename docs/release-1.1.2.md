## 1.1.2 • 13/12/2026

- Reduz a velocidade das nuvens baixas e torna cada camada mais lenta que a anterior. A mudança de direção do vento afeta apenas o deslocamento novo, sem girar a posição acumulada.
- Remove o quadriculado de sombra nas faces internas dos estilos Blocky Voxel e Rounded, preservando o contorno.
- Expõe o ajuste de velocidade no menu de nuvens quando há espaço disponível. Preserva a configuração existente.

Forge 1.20.1. Com o jogo fechado, substitua o JAR anterior. A 100%, as três primeiras camadas se deslocam a aproximadamente 0,28, 0,16 e 0,11 bloco por segundo de jogo.

Testes isolados na RTX 3080 com `tools/cloud_lod_smoke.py` verificaram o deslocamento das três alturas e o sombreado de uma base plana com oito colunas. A maior diferença entre amostras vizinhas no canal vermelho caiu de 10 para 1 em 255. A aparência dentro do jogo ainda precisa de confirmação.
