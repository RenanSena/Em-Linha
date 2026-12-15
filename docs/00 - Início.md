---
tipo: moc
atualizado: 2026-12-15
tags: [moc]
---

# Em Linha: Início

Segundo cérebro do projeto. Toda decisão, pesquisa e combinação fica aqui antes de virar código.

## Como este vault está organizado

| Pasta | O que guarda | Regra |
|---|---|---|
| `01-produto` | Visão, público, concorrência, roadmap | O **porquê** e o **para quem** |
| `02-pesquisa` | Fatos levantados fora do projeto, com fontes | Sempre com link e data |
| `03-design` | Experiência e telas | Fluxos e princípios visuais |
| `04-arquitetura` | Como o sistema é construído hoje | Documento vivo: muda com o código |
| `05-decisoes` | ADRs, decisões numeradas e imutáveis | Não se edita: cria-se uma nova que substitui a anterior |
| `06-reunioes` | Registro de cada sessão de trabalho | Um arquivo por sessão, `AAAA-MM-DD-assunto` |
| `07-analises` | Avaliações técnicas pontuais | Retrato de um momento |
| `08-backlog` | Perguntas em aberto e próximos passos | Sai daqui quando vira decisão |
| `99-templates` | Modelos de nota | Usar sempre ao criar ADR ou reunião |
| `superpowers/specs` | Documentos de design para implementação | Gerados antes de cada projeto |

## Mapa rápido

- Produto: [[visao]] · [[concorrencia]] · [[roadmap]]
- Pesquisa: [[dados-abertos-portugal]] · [[leiria]] · [[reclamacoes-concorrentes]] · [[passageiro-como-fonte]]
- Design: [[fluxo-de-telas]]
- Arquitetura: [[visao-geral]] · [[modelo-de-dados]] · [[stack]]
- Decisões: [[0001-monolito-modular]] · [[0002-gtfs-como-modelo-interno]] · [[0003-fontes-de-posicao-com-confianca]] · [[0004-leiria-como-mercado-inicial]] · [[0005-reestruturar-codigo-existente]] · [[0006-openapi-contract-first]] · [[0007-seguranca-jwt-preparado-keycloak-adiado]] · [[0008-spring-boot-4]] · [[0009-ajustes-ao-spec-na-implementacao-v1]]
- Sessões: [[2026-12-15-descoberta-produto-e-arquitetura]]
- Análises: [[2026-12-14-analise-inicial-codigo-codex]]
- Em aberto: [[pendencias]]
- Design para implementação: [[2026-12-15-em-linha-v1-design]]
- Planos: [[2026-12-15-em-linha-v1-backend]] (backend · 1 de 3)
- Skills do projeto: `.claude/skills/referencia-gtfs` (fontes verificadas, regras GTFS decididas) · `.claude/skills/postgis` (oficial PostGIS; versão fixada em `skills-lock.json`)

## Convenções

- Notas em português; **código, nomes de classes e identificadores em inglês**.
- Toda nota tem frontmatter com `tipo`, `estado` (quando aplicável) e data.
- Estados de ADR: `proposta` → `aceite` → (`substituída por` NNNN).
- Links internos com `[[nome-da-nota]]`; fontes externas sempre com URL.
