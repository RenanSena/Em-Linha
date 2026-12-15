---
tipo: backlog
atualizado: 2026-12-15
tags: [backlog]
---

# Pendências e perguntas em aberto

## Negócio
- [ ] Marcar a abordagem à **Câmara de Leiria** e à **RDL**.
- [ ] Perguntar à RDL: *que sistema de GPS os autocarros têm e como exporta os dados?*
- [ ] Verificar o acesso a tempo real da **CP** (navegante ou pedido direto).
- [ ] Confirmar a licença de reutilização do GTFS da MOBILIS e da CP.
- [ ] Modelo de receita para o passageiro (grátis? anúncios? premium?).

## Pesquisa
- [ ] Ler avaliações do **PAROU** e do **Mobis Leiria** na Google Play e na App Store.
- [ ] Ver se a plataforma **navegante** tem API para programadores.

## Futuro (com gatilho)
- [ ] **n8n** para **alertas** (fonte parada → Telegram/email, a partir do health `sources` do backend) e **onboarding de operadores privados** (contacto → organização do onboarding). Fica **fora do núcleo** (ingestão e chegadas continuam em Java). Entra no Plano 3 (infraestrutura) quando houver a primeira automação de operação ou negócio que se repete todas as semanas. Custo: +1 serviço no VPS (~300–500 MB de RAM), mais superfície exposta e mais manutenção. Decidido em 2026-12-15.

## Técnico
- [x] Fechar a [[stack]].
- [x] Escrever o documento de design completo ([[2026-12-15-em-linha-v1-design]]).
- [ ] **Pedir à Câmara/RDL o GTFS atual da MOBILIS** (primeiro contacto).
- [ ] Registar domínio, criar VPS e destino de backup (tarefas no plano).
