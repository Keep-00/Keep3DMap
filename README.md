# Keep3D Map

Mapa 3D do terreno explorado, somente cliente. Minecraft 26.4.1, NeoForge 26.4.1.5-beta, Java 25.

## Compilar e rodar

```
./gradlew build      # compila e roda os testes
./gradlew runClient  # abre o jogo com o mod
```

## Controles

| Entrada | Ação |
|---|---|
| M | abrir e fechar |
| Scroll | zoom (aproximar entra no 3D, afastar volta ao 2D) |
| Arrastar esquerdo | mover |
| Arrastar direito | rotacionar e inclinar |
| WASD / Q E | mover / rotacionar |
| Espaço | centralizar no jogador |
| Tab | alternar 2D e 3D |

Dados em `<gameDir>/keep3dmap/`.

## Estado da versão 1

Os testes do pacote `core` passam. A integração com Minecraft ainda não foi compilada nem testada no jogo.

Diferenças em relação ao plano:

- O 2D usa o mesmo renderizador do 3D (visto de cima), sem texturas por região.
- O arquivo `.k3r` comprime a região inteira, sem índice por chunk.
- A cor vem da textura encontrada pelo nome do bloco, senão do `MapColor`.
- Água é opaca. No Nether há uma faixa de 40 blocos de altura, conforme o jogador.
- Sem perfis de mapa para servidores com proxy.
- Regiões carregadas ficam na RAM até sair do mundo ou trocar de dimensão.

## Conferir no primeiro teste

- Orientação da imagem (norte para cima, sem espelhamento) em OpenGL e Vulkan.
- Profundidade: faces próximas devem cobrir as distantes.
- `Biome#getWaterColor`, `getFoliageColor` e `DimensionType#hasCeiling` compilam na sua versão.
