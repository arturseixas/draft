# Arri Cam

Câmera de cinema para o Pixel 10 Pro (Kotlin, Camera2, sem dependências externas). Grava HEVC Main10 em ARRI LogC4/AWG4 e em outras curvas log, com uma renderização de monitor que imita a da ARRI.

APK de debug: https://github.com/arturseixas/draft/releases/download/arri-cam-latest/ArriCam-debug.apk
(o GitHub Actions refaz o APK a cada push na branch `apple-log-cam`). A chave de debug fica em `keystore/`, então cada APK novo instala por cima do anterior.

App pessoal, sem ligação com a ARRI. "ARRI", "ALEXA" e "LogC" são marcas da ARRI.

## Perfis de gravação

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

- Lentes: o seletor mostra só as lentes físicas (.5, 1 e 5 na traseira do Pixel 10 Pro), sem paradas de zoom digital como 2x. Zoom digital fica na pinça. Mais a frontal.
- Formato: 4K UHD, HD 1080 ou open gate 4:3 (sensor inteiro no stream da câmera, arquivo no maior 4:3 que o encoder HEVC Main10 aceita, reduzido pela GPU); 24, 25, 30 ou 60 fps; 50 a 200 Mb/s; áudio AAC 48 kHz estéreo; vertical 9:16 com o sensor inteiro.
- Exposição: automática com EV e AE lock, ou manual com EI e obturador em ângulo (180°) ou velocidade.
- Balanço de branco: auto e presets 3200K a 7500K, com trava.
- Foco: AF contínuo, toque para focar, toque longo trava AE/AF, foco manual com lupa 3× e peaking.
- Monitor: renderização ARRI, Rec.709 simples ou log cru; zebra, focus peaking, false color, grade, linhas de corte.
- LUTs: .cube 3D, em dois encaixes (look log → log e exibição), aplicadas só no monitor ou também no arquivo.
- Medição: teste automático de alcance dinâmico (MENU > MEDIÇÃO). Trava o EI no mínimo, varre o obturador de 1/4 s até o menor tempo em meio stop sobre uma folha branca, mede sinal e ruído num recorte de 192×192 do canal verde e calcula os stops entre o clip e SNR 1 / SNR 2. Validado com dados simulados (erro de até 0,3 stop entre 10 e 12 stops).
- Estilos de diretor (botão STYLE): Wes Anderson, Christopher Nolan, Lance Oppenheim, Denis Villeneuve, David Fincher, Wong Kar-wai, Stanley Kubrick, Sofia Coppola, Barry Jenkins, Terrence Malick, Michael Mann, Ari Aster e Glauber Rocha. Cada um é uma correção em LogC4/AWG4 (temperatura, contraste, CDL, tons em sombras e altas luzes, fade, ombro, saturação), gerada como LUT 33³ para o perfil ativo e aplicada no encaixe de look, mais grão, vinheta, linha de corte, guia e notas de filmagem. Exporta .cube para Download/ArriCam. São inspirações, sem ligação com os diretores.
- Galeria: pastas em Movies/ArriCam, pasta de gravação, mover, compartilhar, apagar e player. Clipes antigos de Movies/AppleLogCam são movidos para lá na primeira abertura.

## Arquivos

- `CameraController.kt`: Camera2, câmeras e lentes, controles.
- `CaptureEngine.kt`: loop de frames, rotação, gravação.
- `LogRenderer.kt`: shader com todas as curvas, gamuts, a renderização ARRI, os dois encaixes de LUT e as ferramentas do monitor.
- `MainActivity.kt`, `Views.kt`: interface. `DrTest.kt`: teste de alcance dinâmico e gráfico. `Styles.kt`, `StylePanel.kt`: estilos de diretor. `CineMenu.kt`: menu. `Gallery.kt`: galeria. `Lut.kt`: leitura de .cube. `Settings.kt`: perfis e preferências.

Logs no logcat com a tag `ArriCam`.
