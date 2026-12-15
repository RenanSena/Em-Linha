---
tipo: design
estado: acordado
atualizado: 2026-12-15
tags: [design, ux]
---

# Fluxo de telas do passageiro

Uma mistura de três direções. **Cada tela responde a uma pergunta** e aprofunda-se com toques.

```
[1 Cartão da paragem] --toca no cartão--> [2 Mapa ao vivo] --puxa o painel--> [3 Fita da linha]
 "Quando chega o meu?"                      "Onde está agora?"                   "Já passou? Quantos vêm?"
```

## 1. Cartão da minha paragem (tela inicial)
```
As minhas paragens
┌──────────────────────────────┐
│ Escola Secundária · → Centro │
│ [3]                    3 min │
│ ━━━━━━━━━━━●━━━━━━━━○         │
│ ● AO VIVO · há 6 s  a 2 parag│
│ ⏮ Anterior passou às 08:12   │
└──────────────────────────────┘
│ [7] Hospital   12 min HORÁRIO│
│ 🚆 Linha do Oeste 09:05 HORÁR│
```
- Zero toques para a resposta.
- No primeiro uso (sem favoritos): paragens mais próximas pelo GPS, calculadas só no telemóvel.

## 2. Mapa ao vivo (estilo Uber)
- Mapa em ecrã inteiro, veículo **animado ao longo do desenho da rota** e painel inferior com a chegada, o atraso e a idade do dado.
- A aba "Mapa" abre aqui diretamente.

## 3. Fita da linha
```
 ● passou 08:12 (cinzento)
 ○ Marrazes
 ○ Escola
 🚌 3 min (azul)
 ◉ A minha paragem
 ○ Hospital
 ○ Centro
```
- Mostra todos os veículos da linha entre as paragens. Ninguém em Portugal faz assim.

## Regras transversais
- Selo de **idade do dado** sempre visível.
- **Verde = ao vivo · Amarelo = horário programado.**
- "O anterior passou às…" sempre que houver registo de passagem.
- Autocarro e comboio convivem no mesmo cartão.
- O alerta "taxiiii" (futuro) nasce no cartão da tela 1.

Os mockups da sessão ficaram em `.superpowers/brainstorm/` (local, fora do git).
