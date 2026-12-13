## 1.1.0 • 13/12/2026

- Corrige a perda de emissores após 8 ms de varredura e a retenção de iluminação antiga durante atualizações frequentes.
- Transfere a propagação de luz RGB para um shader de computação com Embeddium. Mantém a leitura dos blocos na CPU e uma alternativa sem compute.
- Evita a segunda varredura de fontes estáticas quando o terreno já recebeu o volume. Agrupa alterações por tick e ignora atualizações fora do alcance.
- Usa a luz do céu que o Embeddium fornece nos vértices e aplica o controle de intensidade aos blocos.

Para Minecraft Forge 1.20.1, substitua o JAR anterior com o jogo fechado. Mantenha o Colored Lighting e GPU Compute ligados.

O build e 35 testes Gradle passaram. Na RTX 3080, o envio do volume e 14 etapas de propagação tiveram mediana de 0,372 ms e p95 de 0,373 ms em 101 amostras após 20 aquecimentos. Medição isolada por consulta de tempo OpenGL em `tools/light_volume_smoke.py`. Exclui varredura do mundo, composição do quadro e demais mods. Não houve medição de FPS nem validação visual dentro do jogo.
