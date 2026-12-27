# Automação da casa: ar-condicionado, lâmpada e PC pelo celular

Controle o ar-condicionado Gree pelo computador e pelo celular, a lâmpada Xiaomi pelo celular, e use o celular para ligar, desligar e mexer no PC. Tudo fala direto com os aparelhos pela rede de casa, sem servidor próprio e sem assinatura.

O projeto tem quatro partes. Instale só as que quiser:

| Parte | O que é | Onde roda |
|---|---|---|
| [Ar-condicionado no Windows](#1-ar-condicionado-no-windows) | Ícone ao lado do relógio que abre um painel de controle | Windows 11 |
| [App do celular](#2-app-do-celular) | Botões **Ar-condicionado**, **Lâmpada** e **PC** no painel rápido | Android 13 ou mais novo |
| [PC pelo celular](#3-pc-pelo-celular) | Serviço que liga, suspende e desliga o PC, com mouse e teclado | Windows 11 + app do celular |
| [Widgets Hora e clima](#4-widgets-hora-e-clima) | 19 widgets para a tela inicial | Android 16 ou mais novo |

![Alguns dos widgets](docs/widgets.png)

## Aparelhos compatíveis

- **Ar-condicionado:** Gree com Wi-Fi que funcione no app Gree+. Testado em um G-Classic Dual Inverter com firmware V3.4.M. O código também cobre o protocolo dos firmwares antigos, mas isso não foi testado em um aparelho real.
- **Lâmpada:** Mi Smart LED Bulb Essential (`yeelink.light.color5`). Outros modelos não foram testados.
- **PC:** ligar à distância exige placa-mãe com Wake-on-LAN.
- **Celular:** testado em um Samsung com One UI.

Antes de começar, o ar e a lâmpada precisam já estar no Wi-Fi, configurados pelos apps oficiais (Gree+ e Mi Home).

## Preparação

Baixe o projeto em **Code > Download ZIP** ou com o Git, e abra o PowerShell dentro da pasta:

```powershell
git clone https://github.com/matheuzs1/automacao-casa.git
cd automacao-casa
```

**Para as partes do Windows (1 e 3):**

```powershell
winget install Microsoft.DotNet.SDK.10
winget install Microsoft.WindowsAppRuntime.2
```

**Para as partes do celular (2, 3 e 4)**, o script de compilação espera estas pastas:

| Pasta | O que colocar |
|---|---|
| `%LOCALAPPDATA%\Android\jdk` | [JDK 21](https://adoptium.net) extraído, com `bin\java.exe` dentro |
| `%LOCALAPPDATA%\Android\gradle-<versão>` | [Gradle](https://gradle.org/releases/) extraído. Usado aqui: 9.9.3 |
| `%LOCALAPPDATA%\Android\Sdk` | Android SDK com plataforma 37.2, build-tools 37 e platform-tools. O [Android Studio](https://developer.android.com/studio) instala nessa pasta |

**Para os scripts Python** (parear por QR e buscar a chave da lâmpada), com o Python 3.12:

```powershell
pip install -r tools\requirements.txt
```

---

## 1. Ar-condicionado no Windows

```powershell
powershell -ExecutionPolicy Bypass -File tools\install.ps1
```

O script compila, copia para `%LOCALAPPDATA%\Programs\GreeAC`, cria o atalho **Ar-condicionado** no Menu Iniciar, ativa o início com o Windows e abre o app. Use `-NoStartup` para não iniciar com o Windows. Para atualizar, rode de novo.

Na primeira vez, o app procura o ar na rede sozinho. Se o Windows perguntar sobre o firewall, permita em redes privadas.

**Uso**
- **Clique no ícone:** abre o painel com temperatura, modo, ventilação, direção do ar e funções. Fecha ao clicar fora ou apertar Esc.
- **Clique direito:** Abrir, Ligar/Desligar, Iniciar com o Windows e Sair.
- **Passar o mouse:** mostra o modo e as temperaturas.
- Mudanças feitas pelo controle remoto, pelo Gree+ ou pelo Google Home aparecem sozinhas: em até 4 s com o painel aberto e 5 min com ele fechado.

**Desinstalar**

```powershell
dotnet "$env:LOCALAPPDATA\Programs\GreeAC\GreeAC.dll" --uninstall
Remove-Item -Recurse "$env:LOCALAPPDATA\Programs\GreeAC", "$env:LOCALAPPDATA\GreeAC"
```

## 2. App do celular

O app não aparece na lista de aplicativos. Ele existe como botões no painel rápido, aquele que desce do topo da tela.

**1. Ative a depuração no celular.** Em *Configurações > Sobre o telefone > Informações do software*, toque 7 vezes em **Número de compilação**. Depois, em *Opções do desenvolvedor*, ligue **Depuração USB**. Em celulares Samsung, desligue o **Bloqueador automático** durante a instalação.

**2. Conecte o cabo USB**, aceite o aviso na tela do celular e rode:

```powershell
powershell -ExecutionPolicy Bypass -File tools\android-build.ps1 -Install
```

**3. Adicione os botões.** Abra o painel rápido, toque em editar e arraste **Ar-condicionado**, **Lâmpada** e **PC**.

<details>
<summary>Instalar por Wi-Fi, sem cabo</summary>

Ligue **Depuração por Wi-Fi** nas opções do desenvolvedor, rode `python tools\pair_qr.py` e escaneie o QR em *Parear dispositivo com código QR*. Se o QR falhar, use `python tools\pair_code.py` e digite o código. Depois:

```powershell
powershell -ExecutionPolicy Bypass -File tools\android-build.ps1 -Install -Device <ip:porta>
```

As partes da lâmpada e do PC ainda precisam do cabo uma vez, para receber as chaves.
</details>

### Ar-condicionado

- Ligar, temperatura de 16 a 30°, direção do ar, ventilação, modo e funções (Turbo, Silêncio, Sleep, Luz, Saúde, X-Fan, Economia).
- **Em casa:** fala direto com o ar pelo Wi-Fi.
- **Fora de casa:** usa a nuvem do Gree+. Conecte sua conta em *Programação > Fora de casa*. A senha não fica salva: o app guarda só um hash, cifrado pelo Keystore do Android.
- **Programação:** liga ou desliga em horários, uma vez ou em dias da semana. No primeiro horário, aceite as notificações e a opção de bateria **Sem restrição**.

### Lâmpada Xiaomi

A lâmpada só obedece a quem tem a chave dela. Para buscar a chave, deixe o celular no cabo e rode:

```powershell
python tools\lamp_token.py
```

Escaneie o QR e entre na conta Xiaomi da lâmpada. A chave vai direto para o app e não aparece na tela. Repita se a lâmpada for pareada de novo no Mi Home, porque a chave muda.

O painel tem brilho, cenas, brancos, cores e horários próprios. A lâmpada só funciona pelo Wi-Fi de casa e com o interruptor da parede ligado.

## 3. PC pelo celular

Instale antes o [app do celular](#2-app-do-celular). Com o celular no cabo, rode como usuário normal e aceite o pedido de administrador:

```powershell
powershell -ExecutionPolicy Bypass -File tools\install-pc-remote.ps1
```

O script cria uma chave, envia ao celular, instala o serviço `PcRemote` em `C:\Program Files\PcRemote` e libera a porta UDP 48620 no firewall, só para a rede local.

| Opção | O que faz |
|---|---|
| `-NewKey` | Troca a chave, por exemplo ao mudar de celular |
| `-Uninstall` | Remove o serviço, os arquivos e a regra do firewall |

**Uso**
- **Ligar:** envia o sinal Wake-on-LAN. O PC para na tela de senha.
- **Desligar:** mostra um aviso de 30 segundos no PC, que pode ser cancelado nos dois lados.
- **Suspender:** imediato, mantém tudo aberto.
- **Mouse:** um dedo move, toque clica, segurar arrasta, dois dedos rolam e toque com dois é o botão direito.
- **Teclado:** usa o teclado do próprio celular, com acento, emoji e ditado, mais Ctrl, Shift, Alt e Win para atalhos.

**Para o Ligar funcionar**
1. Na BIOS, deixe **Wake on LAN** ativado e **ErP** desativado. Os nomes variam conforme a placa.
2. Se ainda assim não ligar, desative a **Inicialização Rápida** do Windows em *Painel de Controle > Opções de Energia > Escolher a função dos botões de energia*.
3. Depois de faltar energia, pode ser preciso ligar o PC uma vez pelo botão.

## 4. Widgets Hora e clima

```powershell
powershell -ExecutionPolicy Bypass -File tools\android-build.ps1 -Module widgets -Install
```

Segure um espaço vazio da tela inicial, toque em **Widgets** e procure **Hora e clima**. O app não aparece na lista de aplicativos.

- **Cidade:** a padrão é São Paulo. Segure o widget e toque em **Configurações** para trocar. A cidade vale para todos os widgets; cor e fonte valem só para aquele.
- **Fundo:** é sempre transparente. O roxo da imagem acima é só para a prévia.
- **Bateria:** a própria tela inicial move a hora, sem o app rodar. A previsão é buscada uma vez por hora no [Open-Meteo](https://open-meteo.com).

<details>
<summary>Lista dos 19 widgets</summary>

| Widget | Mostra |
|---|---|
| Crepúsculo (5x2) | Sol ou lua no arco do dia, com nascer e pôr do sol |
| Painel (2x2) | Mostrador de carro: os traços enchem com os minutos |
| Cartaz (2x2) | Hora e minutos grandes, com a data na lateral |
| Linha (5x1) | Hora, data e clima em uma linha |
| Serra (5x2) | A temperatura do dia em forma de montanha |
| Dia (5x2) | Dia da semana em destaque |
| Hora (5x1) | Só a hora |
| Circuito (5x2) | O dia é uma volta na pista, e o ano conta as voltas |
| Cidade (5x2) | 24 prédios com a altura da temperatura de cada hora |
| Constelação (5x2) | A hora desenhada com estrelas |
| Maré (5x1) | Números que enchem de água até a hora virar |
| Flor (3x2) | 24 pétalas com a temperatura de cada hora |
| Aurora (5x2) | Máximas, mínimas e chance de chuva da semana |
| Vinil (3x2) | Lado A até o meio-dia, lado B depois |
| Lua (2x2) | Fase real da lua e hora |
| Por extenso (5x2) | A hora escrita em palavras |
| Sintonia (5x1) | As horas correm sob um ponteiro, como em um rádio |
| Ano (5x2) | Uma luz para cada dia do ano |
| Praia (5x2) | O sol se põe no mar no horário real |
</details>

---

## Problemas comuns

| Sintoma | O que fazer |
|---|---|
| O ar não é encontrado | Confira se o PC ou celular está na mesma rede do ar. Rede de convidados e isolamento de clientes no roteador bloqueiam |
| O ar parou de responder em tudo | O módulo Wi-Fi do ar pode travar. Desligue o disjuntor do ar por 1 a 2 minutos. Reiniciar o roteador pode não resolver |
| `the phone did not receive the key` | O celular precisa estar no cabo, com a depuração aceita e o app já instalado |
| O celular recusa a instalação | Desligue o Bloqueador automático da Samsung |
| A lâmpada aparece "Sem resposta" | Confira o interruptor da parede e se você está no Wi-Fi de casa |
| O PC não liga | Veja [Para o Ligar funcionar](#3-pc-pelo-celular) |

Vale reservar um IP fixo para cada aparelho no roteador.

## Segurança

- **Nenhuma chave está neste repositório.** As chaves do ar, da lâmpada e do PC são obtidas ou criadas na sua instalação.
- **Onde elas ficam:** no Windows, a do ar é protegida por DPAPI e a do PC fica em um arquivo que só administradores e o sistema leem. No celular, as da lâmpada, do PC e da conta Gree+ são cifradas pelo Keystore, e a do ar fica na área privada do app.
- **PC pelo celular:** cada mensagem é cifrada com AES-256-GCM, e cada comando leva uma senha de uso único, então um pacote gravado não pode ser repetido. Sem a chave certa, o serviço não responde.
- Não abra a porta 48620 no roteador. O projeto foi feito para a rede de casa.
- O arquivo `GreeCloud.kt` tem identificadores do aplicativo Gree+. Eles são iguais para todo mundo e não dão acesso a nenhuma conta.

## Para desenvolvedores

| Pasta | Conteúdo |
|---|---|
| `src/GreeAC.Core` | Protocolo do ar: criptografia, descoberta, comandos e reconexão |
| `src/GreeAC.App` | App do Windows, em WinUI 3 e .NET 10 |
| `src/PcRemote` | Serviço do Windows que recebe os comandos do celular |
| `android/app` | App do celular, em Kotlin e Jetpack Compose |
| `android/widgets` | Widgets Hora e clima |
| `tests/` | Testes automáticos |
| `tools/` | Instaladores, pareamento e utilitários de desenvolvimento |
| `spike/` | Experimentos usados para validar o protocolo e os widgets |
| `docs/PROTOCOLO.md` | Protocolo local do Gree explicado |

```powershell
dotnet test tests\GreeAC.Core.Tests\GreeAC.Core.Tests.csproj
dotnet test tests\PcRemote.Tests\PcRemote.Tests.csproj
```

Para ensaiar o serviço sem desligar nada nem clicar: `dotnet PcRemote.dll --rehearse --key <arquivo> --port <porta>`.

Os arquivos de build ficam em `%LOCALAPPDATA%\GreeAC.build`, fora da pasta do projeto, porque programas de sincronização travam arquivos durante a compilação.

**Por que roda via `dotnet.exe`:** o Smart App Control do Windows 11 bloqueia `.exe` sem assinatura comercial. Por isso os programas são `.dll` executadas pelo `dotnet.exe`, que é assinado pela Microsoft.

**Lâmpada:** usa miIO em UDP na porta 54321. O modelo ignora as chamadas MIoT na rede local e responde só aos comandos antigos da Yeelight: `get_prop`, `set_power`, `set_bright`, `set_ct_abx` e `set_rgb`.

## Licença

[MIT](LICENSE). Componentes de terceiros e suas licenças estão em [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Projeto pessoal, sem ligação com Gree, Xiaomi, Microsoft ou Samsung. Use por sua conta e risco.
