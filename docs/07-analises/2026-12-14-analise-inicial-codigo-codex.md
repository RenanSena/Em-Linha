---
tipo: analise
data: 2026-12-14
tags: [analise, codigo]
---

# Análise inicial do código gerado no Codex (V4)

**Build:** compila. 7 de 8 testes passam. O `ApiTest` não rodou por falta de Docker (Testcontainers).

## Pontos fortes
- Cálculo de horário GTFS "meio-dia − 12h" correto (horário de verão e viagens depois da meia-noite).
- Ingestão defensiva: descarta snapshots velhos, impede regressão temporal e limita tamanhos.
- Concorrência correta no `Timetable` (publicação imutável, `volatile`).
- Testes de integração reais com Testcontainers.

## Problemas
1. A arquitetura descrita (portas e adaptadores) não corresponde à implementada: `JourneyApi` é um controller que guarda estado; `Api` contém a lógica de cache; a porta `Transit` mistura leitura, escrita e ingestão; não há camada de serviço.
2. Redis sem benefício real. (O PostGIS foi depois reavaliado: passa a ser necessário. Ver [[modelo-de-dados]].)
3. Não escala para várias instâncias (o `@Scheduled` roda em todas).
4. `stop_times` inteiro em memória, sem limite de heap no container, e o ZIP lido 3 vezes.
5. Bugs no `Importer`: GTFS inválido é reprocessado a cada 15 s para sempre; sem `gtfs.zip` as posições também param; uma entidade duplicada faz perder o snapshot inteiro; os logs não mostram a causa.
6. Não existe ingestão real: depende de um processo externo inexistente.
7. Clean Code: nomes vagos, números mágicos duplicados entre Java e SQL, chaves em string concatenada, métodos longos, mensagens em português no código.
8. Flutter: widgets com ~570 linhas, `catch (_) {}` a engolir erros, mapa como imagem estática do centro de Lisboa.
9. Histórico com 2 commits gigantes.

Decisão resultante: [[0005-reestruturar-codigo-existente]]
