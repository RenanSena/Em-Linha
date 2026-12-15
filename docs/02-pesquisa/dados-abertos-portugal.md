---
tipo: pesquisa
pesquisado: 2026-12-15
tags: [pesquisa, dados]
---

# Dados abertos de transporte em Portugal

| Fonte | Horários (GTFS) | Tempo real | Notas |
|---|---|---|---|
| **Carris Metropolitana** (AML) | Sim | **Sim, GTFS-RT oficial e aberto** | API v2: https://api.carrismetropolitana.pt/v2/ · docs: https://docs.carrismetropolitana.pt · código: https://github.com/carrismetropolitana/api |
| **CP (comboios)** | Sim (estático, Transitland) | **Sem API oficial aberta encontrada** | Pacotes não oficiais (`comboios`, `build-cp-gtfs`) pedem autorização da CP para produção |
| **navegante (AML)** | — | Plataforma agrega CP, Fertagus, Metro, Carris, MobiCascais, Transtejo… | Não foi encontrado um endpoint público para programadores. **Verificar.** |
| **MOBILIS (Leiria)** | Sim | Não | Ver [[leiria]] |

## Fontes
- https://docs.carrismetropolitana.pt
- https://www.transit.land/feeds/f-eyc-cp
- https://npmjs.com/package/comboios
- https://observador.pt/2026/06/08/navegante-disponibiliza-informacao-em-tempo-real-de-transportes-em-lisboa/
- https://www.dn.pt/sociedade/app-e-site-navegante-tm-agora-informao-em-tempo-real-sobre-transportes-na-rea-metropolitana-de-lisboa
