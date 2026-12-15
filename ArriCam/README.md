# Arri Cam

Câmera de cinema para o Pixel 10 Pro (Kotlin, Camera2, sem dependências externas). Tem dois modos: película (emulação de negativo Kodak copiado em Vision 2383, gravada no arquivo) e log (ARRI LogC4/AWG4 e outras curvas, com LUT opcional).

APK de debug: https://github.com/arturseixas/draft/releases/download/arri-cam-latest/ArriCam-debug.apk
(o GitHub Actions refaz o APK a cada push na branch `apple-log-cam`). A chave de debug fica em `keystore/`, então cada APK novo instala por cima do anterior.

App pessoal, sem ligação com a ARRI. "ARRI", "ALEXA" e "LogC" são marcas da ARRI.

## Emulação de película

O modo FILME passa cada quadro por um negativo e uma cópia de cinema, calculados a partir das fichas técnicas da Kodak (perfis do spektrafilm, de Andrea Volpato, CC BY-SA 4.0). O cálculo espectral roda no computador e vira duas LUTs 3D por look (`tools/film`); o celular faz o resto na GPU:

1. Luz da cena (BT.2020 linear) vira espectro (base de Mallett 2019) sob o iluminante de referência do negativo (D55 nos daylight, tungstênio nos T), e cada camada do negativo recebe a sua exposição pela sensibilidade espectral publicada.
2. LUT do negativo: curva característica de cada camada com acopladores DIR (inibição na mesma camada e entre camadas, que dá a saturação do filme). Saída: densidade C, M e Y.
3. Grão: somado na densidade de cada camada, proporcional à raiz da densidade. A amplitude sai da granularidade RMS da Kodak (abertura de 48 µm) reduzida pela lei de Selwyn para o tamanho de um pixel no negativo, que depende da bitola e da resolução. Por isso 16 mm tem grão grande, 35 mm fino e IMAX quase nenhum, e o monitor mostra o mesmo grão que o arquivo em escala.
4. LUT da cópia: densidade espectral do negativo (corantes + máscara laranja) na copiadora (halógena 3400 K com filtro KG3), luzes de cópia por canal acertadas para o cinza 18% sair neutro em densidade visual de LAD, curvas da Vision 2383, e projeção com lâmpada de xenônio (Kinoton 75P), adaptada para D65 e Rec.709 gamma 2.4.
5. Efeitos do quadro: halation (luz que volta da base, 50 µm, mais forte na camada vermelha, com reforço nas altas luzes que o sensor clipou), espalhamento na emulsão (5 µm, a camada vermelha mais macia), vinheta da lente, oscilação de luz de 0,5% por quadro, tremor do projetor e as tarjas da proporção.

| Look | Negativo | Bitola | Proporção | Acabamento |
|---|---|---|---|---|
| 250D | Vision3 250D 5207 | 35 mm | quadro inteiro | neutro |
| 500T | Vision3 500T 5219 | 35 mm | quadro inteiro | neutro |
| 16 MM | Vision3 500T 7219 | Super 16 | quadro inteiro | neutro |
| NOLAN | Vision3 250D 5207 | IMAX 15-perf 65 mm | 1.43:1 | fotoquímico, cópia 70 mm 2383 (Oppenheimer, Dunkirk) |
| NOLAN P&B | Double-X 5222 (gama 0,65, RMS 14) | IMAX 65 mm | 1.43:1 | copiado em filme colorido, como no Oppenheimer |
| WES 1930 | Vision3 200T 5213 | 35 mm Academy | 1.37:1 | desbotado e pastel (Grand Budapest, partes de 1930) |
| WES 1960 | Vision3 200T 5213 | 35 mm anamórfico | 2.39:1 | quente, amarelo e verde realçados (partes de 1960) |
| KUBRICK | Eastman 100T 5247 II (aproximado) | 35 mm | 1.85:1 | vermelhos fortes, verdes frios, céu claro, ~8 stops (O Iluminado) |
| TARANTINO | Vision3 500T 5219 puxado | 35 mm anamórfico | 2.39:1 | Technicolor IB: cor cheia, pele funda, azul nas sombras |
| A24 | Vision3 500T 5219 | 35 mm | 1.33:1 | escuro, altas luzes contidas e creme-oliva, pretos fundos, pouca saturação |

O A24 foi calibrado por estatística (`tools/film/fit_a24.py`): um trailer do Pixels regradeado "como se fosse da A24" contra stills do filme original. Medidas nos quadros claros do vídeo contra as stills: mediana 0,15 contra 0,28 (código), 99% em 0,61 contra 0,96, pretos em 0,013, croma ×0,77, e tom amarelo-oliva crescendo com o brilho (b* +3,6 nas sombras, +17,6 nos meios, +30 nas altas luzes). O ajuste mexe em cinza médio da cópia, teto de branco, ponto de preto, contraste do negativo, saturação e três tons.

O acabamento de cada filme entra como marcação de laboratório/DI sobre o negativo, no espaço de exposição neutra equivalente (a saturação não mexe no cinza e os deslocamentos agem como luzes de cópia). O look desbotado do Wes 1930 usa pré-flash da cópia. Todas as cópias têm 0,15% de flare de projeção.

Grão por camada (×1000, abertura de 48 µm, trecho reto, lido das fichas Kodak): 250D 5 / 6,5 / 13 (R/G/B), 500T 6 / 7,5 / 20, 200T 5 / 6 / 11, Double-X 14. No Vision3 o grão é mais forte no pé da curva (até 1,6×); no P&B cresce com a densidade. O 5247 usa valores estimados.

Halation: 2% na camada vermelha e 0,6% na verde (Vision3 com remjet), raio de 50 µm, com reforço de até 16× nas fontes de luz que o sensor clipou. Bloom: brilho da lente de 0,6% a 1,6% da luz, raio de 2,5% do quadro (oval no anamórfico).

Balanço de branco: no modo película a câmera fica fixa na luz do negativo (5500 K nos estoques D, 3200 K nos T), como filme de verdade. O botão 85 aparece nos estoques T para filmar de dia.

O 5247 e o 5222 não estão nos dados do spektrafilm: o 5247 usa o 200T com mais contraste, pé e ombro mais curtos, mais acoplamento entre camadas e a marcação descrita acima; o 5222 é um negativo pancromático modelado.

O arquivo do modo película sai em Rec.709 (é o look final). Para tratar depois, use o modo LOG.

## Perfis de gravação (modo LOG)

| Perfil | Curva | Gamut | Entrada no editor |
|---|---|---|---|
| ARRI LOGC4 | LogC4 (spec ARRI, igual em todo EI) | ARRI Wide Gamut 4 | ARRI LogC4 / AWG4 |
| ARRI LOGC3 | LogC3 EI 800 | ARRI Wide Gamut 3 | ARRI LogC3 / AWG3 |
| APPLE LOG | Apple Log (white paper) | Rec.2020 | Apple Log |
| S-LOG3 | Sony S-Log3 | S-Gamut3.Cine | S-Log3 / S-Gamut3.Cine |
| V-LOG | Panasonic V-Log | V-Gamut | V-Log / V-Gamut |
| HLG | BT.2100 HLG | Rec.2020 | Rec.2100 HLG |
| ARRI 709 | renderização ARRI (emulação) | Rec.709 gamma 2.4 | Rec.709 |
| REC.709 | Rec.709 com ombro suave | Rec.709 | Rec.709 |

As curvas foram conferidas contra a biblioteca colour-science (diferença zero). Cinza 18%: LogC4 0,2784, LogC3 0,391, S-Log3 0,411, V-Log 0,423, Apple Log 0,488.

O Android não tem rótulo de cor para essas curvas, então os perfis log saem marcados como BT.2020 + HLG. No DaVinci Resolve, Premiere ou Final Cut, defina a entrada do clipe pela tabela acima.

## Ciência de cor

O folheto da ALEXA 35 descreve a REVEAL como debayer (ADA-7), motor de cor (ACE4), espaço AWG4, curva LogC4 e por fim uma LUT de exibição. No app:

- Debayer e motor de cor são do ISP do Pixel. O app recebe HLG10 em BT.2020 e converte para luz de cena linear (branco difuso = 1,0).
- AWG4 e LogC4 são a matemática pública da ARRI, então o arquivo LogC4 é colorimetricamente LogC4/AWG4.
- A renderização do monitor "ARRI (emulação)" é uma aproximação, não a LUT da ARRI: curva de tom por canal em AWG4 (cinza 18% em 0,40, branco 90% em 0,82, rolloff até o clip do sensor), compressão de gamut por distância (método do ACES Reference Gamut Compression) e saída Rec.709 gamma 2.4. O efeito é altas luzes que desaturam aos poucos e pele que segura mais exposição antes de estourar.
- Para a imagem oficial: grave em ARRI LOGC4 e importe `ARRI_LogC4-to-Gamma24_Rec709-D65_v1_33.cube` (pacote de LUTs da ALEXA 35, grátis no site da ARRI) como LUT de exibição. Os looks da ARRI Look Library para LogC4 (log → log) entram como look criativo, antes da LUT de exibição, como na câmera.
- A faixa dinâmica continua sendo a do HLG10 do Pixel (o topo cai em LogC4 0,55). O app não cria latitude que o sensor não entregou.

## Funções

- Interface: tela limpa com o seletor de looks embaixo (arraste ou toque), lentes, botão de gravar, galeria e troca de câmera. Em cima ficam lanterna, modo (FILME/LOG), resolução e fps (toque para trocar), controles manuais e ajustes. Os controles manuais (exposição, ISO, obturador, branco, foco) ficam escondidos atrás do botão de controles.
- Lentes: o seletor mostra só as lentes físicas (.5, 1 e 5 na traseira do Pixel 10 Pro), sem paradas de zoom digital como 2x. Zoom digital fica na pinça. Mais a frontal.
- Formato: 4K UHD, HD 1080 ou open gate 4:3 (sensor inteiro no stream da câmera, arquivo no maior 4:3 que o encoder HEVC Main10 aceita, reduzido pela GPU); 24, 25, 30 ou 60 fps; 50 a 200 Mb/s; áudio AAC 48 kHz estéreo; vertical 9:16 com o sensor inteiro.
- Exposição: automática com EV e AE lock, ou manual com EI e obturador em ângulo (180°) ou velocidade.
- Balanço de branco: auto e presets 3200K a 7500K, com trava.
- Foco: AF contínuo, toque para focar, toque longo trava AE/AF, foco manual com lupa 3× e peaking.
- Monitor: renderização ARRI, Rec.709 simples ou log cru; zebra, focus peaking, false color, grade, linhas de corte.
- LUTs: .cube 3D, em dois encaixes (look log → log e exibição), aplicadas só no monitor ou também no arquivo.
- Medição: teste automático de alcance dinâmico (Ajustes > Ferramentas). Trava o EI no mínimo, varre o obturador de 1/4 s até o menor tempo em meio stop sobre uma folha branca, mede sinal e ruído num recorte de 192×192 do canal verde e calcula os stops entre o clip e SNR 1 / SNR 2. Validado com dados simulados (erro de até 0,3 stop entre 10 e 12 stops).
- Galeria: pastas em Movies/ArriCam, pasta de gravação, mover, compartilhar, apagar e player. Clipes antigos de Movies/AppleLogCam são movidos para lá na primeira abertura.

## Arquivos

- `CameraController.kt`: Camera2, câmeras e lentes, controles.
- `CaptureEngine.kt`: loop de frames, rotação, gravação.
- `LogRenderer.kt`: shader com todas as curvas, gamuts, a renderização ARRI, os dois encaixes de LUT e as ferramentas do monitor.
- `Film.kt`: leitura dos looks de película (`assets/film/*.flm`: cabeçalho JSON + LUT do negativo 33³ + LUT da cópia 49³ em half float).
- `MainActivity.kt`, `Views.kt`, `Controls.kt`, `Sheet.kt`: interface e tela de ajustes. `DrTest.kt`: teste de alcance dinâmico. `Gallery.kt`: galeria. `Lut.kt`: leitura de .cube. `Settings.kt`: perfis e preferências.
- `tools/film`: modelo espectral em Python (`model.py`), geração das LUTs (`gen_luts.py <pasta de saída>`) e a referência em numpy do shader (`sim.py`). Precisa de numpy, scipy e colour-science.

Logs no logcat com a tag `ArriCam`.
