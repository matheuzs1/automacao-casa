# Protocolo local do Gree

O módulo Wi-Fi da Gree responde direto na LAN, em **UDP porta 7000**, com JSON criptografado em AES. A base veio de projetos open source:

- `greeclimate`, em Python, usado pela integração Gree do Home Assistant
- `tomikaa87/gree-remote`, com documentação do protocolo e cliente de referência

## Fluxo

1. **Descoberta:** envie `{"t":"scan"}` por broadcast na porta 7000. O ar responde com um `pack` criptografado com a chave genérica. Esse pack traz `mac`, `name`, `ver` (versão do firmware) e `brand`.
2. **Bind:** envie `{"mac":"<mac>","t":"bind","uid":0}`, criptografado com a chave genérica. A resposta `bindok` traz a **chave exclusiva** do aparelho. Guarde essa chave.
3. **Status:** envie `{"cols":[...],"mac":"<mac>","t":"status"}`. A resposta `dat` traz os valores na mesma ordem de `cols`.
4. **Comando:** envie `{"opt":["Pow","SetTem"],"p":[1,23],"t":"cmd"}`. A resposta é `res`.

O envelope externo é sempre este:

```json
{"cid":"app","i":0,"t":"pack","uid":0,"tcid":"<mac>","pack":"<base64>"}
```

Use `"i":1` no bind.

## Criptografia: existem duas variantes de firmware

| Firmware | Algoritmo | Chave genérica | Extras |
|---|---|---|---|
| Antigo (V1.x) | AES-128-ECB, PKCS7, Base64 | `a3K8Bx%2r8Y7#xDh` | nenhum |
| Novo (V2.x / V3.x) | AES-128-GCM | `{yxAHAY_Lm6pbC/<` | IV hex `5440784449675a516c5e6313`, AAD `qualcomm-test`, tag em Base64 no campo `"tag"` |

Estratégia: tente o bind em ECB. Se não houver resposta, tente em GCM. Guarde qual variante funcionou.

## Parâmetros principais

| Chave | Significado | Valores |
|---|---|---|
| `Pow` | ligado | 0/1 |
| `Mod` | modo | 0 auto, 1 frio, 2 desumidificar, 3 ventilar, 4 quente |
| `SetTem` | temperatura alvo | 16–30 °C |
| `TemSen` | temperatura ambiente | em muitos firmwares vem com **+40** de offset |
| `WdSpd` | ventilação | 0 auto, 1–5 |
| `Tur` / `Quiet` | turbo / silencioso | 0/1 (`Quiet` às vezes 0–2) |
| `SwUpDn` / `SwingLfRig` | swing vertical / horizontal | 0 desligado, 1 contínuo, 2–11 posições |
| `SwhSlp` | sleep | 0/1 |
| `Lig` | luz do display | 0/1 |
| `Health`, `Air`, `Blo` | ionizador, ar fresco, X-Fan (secagem) | 0/1 |
| `SvSt` | economia | 0/1 |
| `TemUn` | unidade | 0 °C |

## Observações práticas

- O firmware V3.4.M responde ao scan em ECB, mas usa GCM no bind, no status e nos comandos.
- O texto decifrado pode ter lixo depois da última `}`. Corte ali antes de ler o JSON.
- O bind local não desvincula o aparelho do Gree+ nem do Google Home.
- Consultas muito frequentes podem travar o módulo Wi-Fi. O app lê a cada 4 s com o painel aberto e a cada 5 min com ele fechado.
