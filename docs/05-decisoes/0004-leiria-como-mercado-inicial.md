---
tipo: adr
numero: 0004
estado: aceite
data: 2026-12-15
tags: [adr, produto]
---

# ADR 0004: Leiria como mercado inicial, com demo de tempo real em Lisboa

## Contexto
O fundador está em Leiria e conhece as dores locais. Leiria não tem feed de tempo real, mas a Câmara reconhece o problema e tem verba (~€740 mil). Lisboa tem dados abertos de qualidade (Carris Metropolitana), mas é onde os concorrentes estão mais fortes.

## Decisão
Lançar em Leiria (MOBILIS + CP Linha do Oeste). Abordar primeiro a Câmara e a RDL. Usar a Carris Metropolitana para demonstrar o tempo real com dado verdadeiro.

## Consequências
- Somos obrigados a construir desde cedo a ingestão de fontes próprias, que é o diferencial.
- Sem parceria, Leiria mostra só horários. Para esse caso há o plano B ([[roadmap]]).
