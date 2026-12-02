# 📦 Pacote de Tasks para Implementação — ChefBot Telegram

Este diretório contém o plano completo, detalhado e modular de correções e melhorias para o **ChefBot Telegram**, estruturado para que qualquer modelo de linguagem (LLM) ou desenvolvedor execute passo a passo com total segurança e testes automatizados.

---

## 🗂️ Índice das Tasks

| Arquivo | Título | Foco Principal |
| :--- | :--- | :--- |
| [00_INSTRUCOES_MESTRE_AI.md](file:///home/bruno/projetos_Java/ChefBot_Telegram/tasks/00_INSTRUCOES_MESTRE_AI.md) | **Guia Mestre de Execução para IA** | Regras, ciclo TDD, diretrizes de segurança |
| [TASK_00_CONFIGURACAO_E_AMBIENTE_DE_TESTES.md](file:///home/bruno/projetos_Java/ChefBot_Telegram/tasks/TASK_00_CONFIGURACAO_E_AMBIENTE_DE_TESTES.md) | **Configuração & Testes Isolados** | Habilitar `./gradlew test` sem falha de `@Value` ou Telegram real |
| [TASK_01_CORRECAO_MODELOS_E_CLIENTE_GEMINI.md](file:///home/bruno/projetos_Java/ChefBot_Telegram/tasks/TASK_01_CORRECAO_MODELOS_E_CLIENTE_GEMINI.md) | **Modelos Gemini & RestClient** | Corrigir modelos inexistentes (404) e configurar timeouts de rede |
| [TASK_02_MOTOR_DE_BUSCA_NORMALIZACAO_E_TOKENIZACAO.md](file:///home/bruno/projetos_Java/ChefBot_Telegram/tasks/TASK_02_MOTOR_DE_BUSCA_NORMALIZACAO_E_TOKENIZACAO.md) | **Motor de Busca de Receitas** | Tokenização, stopwords, múltiplos termos, busca em preparo e ranking |
| [TASK_03_UX_E_APRESENTACAO_DE_BUSCA_TELEGRAM.md](file:///home/bruno/projetos_Java/ChefBot_Telegram/tasks/TASK_03_UX_E_APRESENTACAO_DE_BUSCA_TELEGRAM.md) | **UX & Apresentação de Busca** | Resumo compacto contra spam, sugestões quando não achar e linguagem natural |
| [TASK_04_PERSISTENCIA_E_INTEGRIDADE_ATUALIZACAO_JPA.md](file:///home/bruno/projetos_Java/ChefBot_Telegram/tasks/TASK_04_PERSISTENCIA_E_INTEGRIDADE_ATUALIZACAO_JPA.md) | **Persistência JPA ao Atualizar** | Prevenção de perda acidental de ingredientes e integridade de coleções |
| [TASK_05_LOGICA_DE_ATUALIZACAO_COM_IA_E_PROMPT.md](file:///home/bruno/projetos_Java/ChefBot_Telegram/tasks/TASK_05_LOGICA_DE_ATUALIZACAO_COM_IA_E_PROMPT.md) | **Lógica e Prompt da IA para Edição** | Blindagem contra alucinação de ingredientes e atalhos rápidos sem IA |
| [TASK_06_FLUXO_CONVERSACIONAL_E_ESTADO_DE_EDICAO.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_06_FLUXO_CONVERSACIONAL_E_ESTADO_DE_EDICAO.md) | **Fluxo Conversacional e Estado** | Edição em 2 etapas (`/atualizar 1` -> texto), `/cancelar` e busca por nome |
| [TASK_07_ROBUSTEZ_TELEGRAM_FORMATACAO_E_MIDIA.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_07_ROBUSTEZ_TELEGRAM_FORMATACAO_E_MIDIA.md) | **Formatação Segura e Áudios** | Migração para HTML seguro e suporte a arquivos de áudio além de notas de voz |
| [TASK_08_PWA_APP_MOBILE.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_08_PWA_APP_MOBILE.md) | **PWA & Instalação Mobile** | Manifest, Service Worker, ícones e modo tela cheia standalone no celular |
| [TASK_09_AUTENTICACAO_SPRING_SECURITY_JWT.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_09_AUTENTICACAO_SPRING_SECURITY_JWT.md) | **Autenticação & JWT** | Spring Security, login/registro, tokens JWT e proteção das rotas REST |
| [TASK_10_MULTITENANT_SINCRONIZACAO_TELEGRAM.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_10_MULTITENANT_SINCRONIZACAO_TELEGRAM.md) | **Multi-tenant & Sincronização** | Isolamento por usuário e vínculo de caderno entre Web/App e Telegram (`/vincular`) |
| [TASK_11_CONTAINER_POSTGRES_DEPLOY_NUVEM.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_11_CONTAINER_POSTGRES_DEPLOY_NUVEM.md) | **Deploy em Nuvem & PostgreSQL** | Dockerfile, profile de produção e deploy gratuito em nuvem (Render/Railway) |
| [TASK_12_MODELO_SOCIAL_VISIBILIDADE_E_FORK.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_12_MODELO_SOCIAL_VISIBILIDADE_E_FORK.md) | **Visibilidade, Tags & Fork** | Campo `isPublic`, tags de dieta/tempo, clone independente e contagem de forks |
| [TASK_13_SISTEMA_DE_SEGUIDORES_E_PERFIS.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_13_SISTEMA_DE_SEGUIDORES_E_PERFIS.md) | **Seguidores & Perfis de Chefs** | Grafo social (seguir/deixar de seguir), contadores e busca de chefs (@username) |
| [TASK_14_PWA_BOTTOM_NAVIGATION_ESTILO_INSTAGRAM.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_14_PWA_BOTTOM_NAVIGATION_ESTILO_INSTAGRAM.md) | **PWA Bottom Bar Estilo Instagram** | Barra inferior com 3 abas (Explorar, Minhas Receitas com [+], Perfil) e ação de clonar |
| [TASK_15_CACHE_LOCAL_E_INICIALIZACAO_INSTANTANEA.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_15_CACHE_LOCAL_E_INICIALIZACAO_INSTANTANEA.md) | **Cache Local & Instant Boot (SWR)** | Eliminar telas de carregamento brancas; abrir instantaneamente com dados locais e sync em background |
| [TASK_16_OTIMIZACAO_ATIVOS_E_SERVICE_WORKER.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_16_OTIMIZACAO_ATIVOS_E_SERVICE_WORKER.md) | **Ativos Locais & Service Worker Cache** | Desacoplar CDNs bloqueantes no `<head>`, cache-first de assets estáticos e suporte offline robusto |
| [TASK_17_SPRING_CACHE_E_PERFORMANCE_BACKEND.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_17_SPRING_CACHE_E_PERFORMANCE_BACKEND.md) | **Spring Cache & Consultas Otimizadas** | `@Cacheable`, `@CacheEvict`, cache em memória no Spring Boot para mitigar latência do banco na nuvem |
| [TASK_18_OPTIMISTIC_UI_E_FEEDBACK_ASSINCRONO.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_18_OPTIMISTIC_UI_E_FEEDBACK_ASSINCRONO.md) | **UI Otimista & Toasts Não Bloqueantes** | Resposta visual imediata (0ms) ao seguir, alternar visibilidade e puxar receitas, com rollback em caso de falha |
| [TASK_19_MODO_COZINHA_E_COMPARTILHAMENTO.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_19_MODO_COZINHA_E_COMPARTILHAMENTO.md) | **Modo Cozinha & Compartilhamento** | Tela sempre ativa (WakeLock), checklist de ingredientes e compartilhamento nativo |
| [TASK_20_UX_GRAVACAO_AUDIO_WAVEFORM.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_20_UX_GRAVACAO_AUDIO_WAVEFORM.md) | **UX de Gravação de Áudio (Waveform & Timer)** | Botão vermelho com mudança de estado/cor ao gravar, barrinhas dinâmicas estilo WhatsApp e cronômetro |
| [TASK_21_CORRECAO_ZINDEX_ERROS_MODAIS.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_21_CORRECAO_ZINDEX_ERROS_MODAIS.md) | **Correção de Z-Index & Erros em Modais** | Exibir Toast de erro acima do modal borrado e adicionar alerta inline no modal de adicionar receita |
| [TASK_22_BOTAO_VISUALIZAR_SENHA_AUTH.md](file:///home/bruno/meusProjetos/ChefBot_Telegram/tasks/TASK_22_BOTAO_VISUALIZAR_SENHA_AUTH.md) | **Botão Visualizar Senha (Login & Cadastro)** | Ícone de olho para mostrar/ocultar senha nos campos de Login, Cadastro e Redefinição |

---

## 🚀 Como Executar

Para orientar uma IA a executar uma das tasks, basta passar o prompt:
> *"Por favor, leia o arquivo `/home/bruno/projetos_Java/ChefBot_Telegram/tasks/00_INSTRUCOES_MESTRE_AI.md` e em seguida implemente exclusivamente a task descrita em `/home/bruno/projetos_Java/ChefBot_Telegram/tasks/TASK_XX_....md`. Não avance para outra task até que os testes passem com 100% de sucesso."*
