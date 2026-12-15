---
tipo: pesquisa
atualizado: 2026-12-15
tags: [pesquisa, dados, privacidade]
---

# Passageiro como fonte de rastreamento

**Conclusão:** é válido como **fonte complementar**, não como base do produto. O modelo de dados fica preparado desde já ([[0003-fontes-de-posicao-com-confianca]]), mas a funcionalidade não entra na v1.

## Problemas
1. **Arranque a frio:** precisa de vários passageiros no mesmo veículo ao mesmo tempo. No início não há essa densidade.
2. **Confirmar que a pessoa está no veículo:** um carro ao lado gera o mesmo sinal. Exige cruzar trajetória, rota, velocidade e paragens, e confirmar com mais de um passageiro.
3. **RGPD:** localização contínua é dado pessoal. Exige consentimento explícito, anonimização, retenção curta e provavelmente uma DPIA.
4. **iOS e Android** restringem a localização em segundo plano.
5. **Bateria**, que leva à desinstalação.

## Formas mais leves (plano B do [[roadmap]])
- **Check-in:** o passageiro toca em "estou neste autocarro" e partilha a posição só durante a viagem.
- **"Acabou de passar":** um toque na paragem. Custo quase zero e responde à dor nº 1.

Referências de mercado: Moovit e Transit (Canadá/EUA) só ativaram o crowdsourcing depois de ter muitos utilizadores.
