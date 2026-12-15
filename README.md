# 🐱 ChefCat — Caderno de Receitas Inteligente com IA

> **Aplicativo web (PWA Mobile-First) para extração, organização e edição de receitas culinárias por Áudio, Texto ou Link de Vídeo, potencializado por Inteligência Artificial Multimodal (Google Gemini).**

---

### 🌐 Acesse a Aplicação Online (Produção)

A aplicação está hospedada e ativa no Render. Você pode acessar diretamente pelo link ou escanear o QR Code abaixo com a câmera do seu celular:

<div align="center">

[![Acessar ChefCat](https://img.shields.io/badge/Acessar_ChefCat-https%3A%2F%2Fchefbot--zekr.onrender.com-F97316?style=for-the-badge&logo=render)](https://chefbot-zekr.onrender.com)

<br/>

<a href="https://chefbot-zekr.onrender.com">
  <img src="./qrcode.png" alt="QR Code ChefCat" width="180" style="border-radius: 12px; box-shadow: 0 4px 12px rgba(0,0,0,0.15);" />
</a>

<p><em>Aponte a câmera do celular para abrir o Web App e instalar como aplicativo</em></p>

</div>

---

![Status](https://img.shields.io/badge/Status-Produção%20Ativa-brightgreen?style=for-the-badge)
![Java](https://img.shields.io/badge/Java-21-orange?style=for-the-badge&logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.1-brightgreen?style=for-the-badge&logo=springboot)
![Python](https://img.shields.io/badge/Python-3.12%20%2B%20FastAPI-3776AB?style=for-the-badge&logo=fastapi)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16%20%2F%20JSONB-blue?style=for-the-badge&logo=postgresql)
![Google Gemini](https://img.shields.io/badge/Google%20Gemini%20AI-Multimodal-purple?style=for-the-badge&logo=googlegemini)
![PWA](https://img.shields.io/badge/Frontend-PWA%20Mobile--First-F97316?style=for-the-badge&logo=pwa)

---

## 📌 Sobre o Projeto

O **ChefCat** elimina o atrito de cadastrar e organizar receitas culinárias. Em vez de preencher formulários manuais longos, o usuário pode:
- **Gravar um áudio** pelo microfone (incluindo receitas faladas longas),
- **Colar um texto informal**, ou
- **Colar o link de um vídeo curto** (**YouTube Shorts**, **Instagram Reels** ou **TikTok**).

A aplicação combina um **backend Java/Spring Boot** com um **microsserviço Python isolado (`video-extractor`)** e a API Multimodal do **Google Gemini**, cruzando áudio falado, legendas e frames visuais do vídeo para extrair título, categoria oficial (entre 9 categorias padronizadas), ingredientes, medidas brasileiras informais, modo de preparo, autor e o link original do vídeo.

---

## 🚀 Principais Funcionalidades

- 🎬 **Importação por Link de Vídeo (Shorts, Reels e TikTok):**
  - Microsserviço dedicado (`FastAPI + yt-dlp + ffmpeg + Node.js 20`) extrai áudio comprimido (`.ogg`/`.mp3`), até 6 keyframes JPEG (`≤ 768px`) e descrição via streaming `multipart/form-data` (teto `4 MB`), protegendo a JVM (`-Xmx512m`) e reduzindo o consumo de tokens no Gemini.
  - Suporte automático a vídeos `> 90s` que já possuam a receita completa na legenda/descrição (`caption-only`), fallback inteligente para colar legenda como texto em bloqueios anti-bot e salvamento do link original (`sourceVideoUrl`) com botão direto no detalhe da receita.
- 🎙️ **Captura por Voz & Áudios Longos:** Gravador estilo mensageiro com waveform em tempo real e player laranja customizado (`MediaRecorder API`). Áudios até `8 MB` vão inline; gravações maiores (até `50 MB`) usam automaticamente a **Gemini Files API** com limpeza no `finally`.
- ✍️ **Extração por Texto & Edição com IA:** Estrutura textos informais em ficha técnica e permite alterar receitas existentes por comando natural (`POST /api/recipes/{id}/ai-update`).
- 📲 **PWA Mobile-First (Dark Mode & Light Mode):**
  - Splash screen animada em laranja estilo Duolingo, navegação inferior de 5 abas (`Caderno | Vídeos | + | Explorar | Perfil`), alternância entre **Dark Mode** (padrão) e **Light Mode**.
  - Bottom sheets arrastáveis para cima/baixo com fechamento ao tocar fora, pop-up inferior pós-cadastro com botão **Ver** (rolagem direta até o card) e modal customizado de confirmação de exclusão.
- 🔐 **Segurança & Defesa em Profundidade:**
  - Autenticação JWT Stateless (`HS256` com validação fail-closed em `prod`), `BCryptPasswordEncoder` e recuperação de senha com token temporário.
  - Proteção **Anti-SSRF** em duas camadas (`VideoUrlValidator` em Java + `security.py` em Python) com allowlist estrita de domínios/paths, bloqueio de IPs privados IPv4/IPv6, `ssrf_dns_guard`, `Redirect.NEVER`, autenticação interna via `X-Internal-Token`, idempotência (`120s`) e rate limit configurável.

---

## 🛠️ Arquitetura e Tecnologias

```text
├── ChefBot_Telegram/ (Core API — Spring Boot 4.1.1 / Java 21)
│   ├── controller/   (AuthController, RecipeController, GlobalExceptionHandler)
│   ├── service/      (GeminiService, VideoImportService, RecipeService, UserService)
│   ├── client/       (VideoExtractorClient, MultipartResponseParser)
│   ├── security/     (SecurityConfig, JwtAuthFilter, JwtService, VideoUrlValidator)
│   ├── model/ & dto/ (JPA + JSONB para ingredients/instructions, source_video_url)
│   ├── config/       (RestClientConfig HTTP/1.1, DatabaseMigrationConfig)
│   └── static/       (PWA Vanilla: index.html, Tailwind CDN, Lucide Icons, manifest.json)
│
└── ChefBot_Telegram/video-extractor/ (Microsserviço Python 3.12 + FastAPI)
    ├── app/main.py       (GET /health, POST /v1/extract multipart/form-data)
    ├── app/extractor.py  (Probe <= 90s, yt-dlp SDK, ffmpeg áudio + keyframes JPEG)
    ├── app/security.py   (Anti-SSRF, resolve_safe_redirects, ssrf_dns_guard, X-Internal-Token)
    └── Dockerfile        (python:3.12-slim + ffmpeg + Node.js 20 LTS, não-root UID 10001)
```

---

## 💻 Como Executar Localmente

### Pré-requisitos
- **Java JDK 21+**
- **Docker** e **Docker Compose** *(recomendado para PostgreSQL 16 + `video-extractor` com `ffmpeg` e Node.js 20)*
- *(Opcional para rodar o extrator fora do Docker)* **Python 3.12+**, `ffmpeg` e `Node.js 20+`

### 1. Clonar o Repositório
```bash
git clone https://github.com/Brunooliveira808/Caderno_Receitas.git
cd Caderno_Receitas/ChefBot_Telegram
```

### 2. Configurar Variáveis de Ambiente
Copie os exemplos (sem versionar arquivos com chaves reais):
```bash
cp .env.example .env
cp src/main/resources/application.properties.example src/main/resources/application.properties
```
Defina `GEMINI_API_KEY` (Google AI Studio) no `.env` ou no ambiente.

### 3. Rodar com Docker Compose (Stack Completa Isolada)
```bash
docker compose up -d --build
```
O `docker-compose.yml` sobe:
- `postgres` (rede interna `db-net`)
- `video-extractor` (porta `8001` apenas interna, usuário não-root, `read_only` + `tmpfs`)
- `app` em `http://127.0.0.1:8080`

### 4. Rodar em Modo Desenvolvimento (`bootRun`) & Suíte de Testes
```bash
# Testes Java (H2 em memória + MockRestServiceServer / MockMvc)
./gradlew test

# Testes Python do microsserviço video-extractor
cd video-extractor
python3 -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt
pytest -v

# Subir backend local com profile dev (PostgreSQL na porta 5434)
SPRING_PROFILES_ACTIVE=dev ./gradlew bootRun
```
Acesse no navegador: **`http://localhost:8080`**

---

## ☁️ Deploy em Produção (Docker + Render)

O repositório suporta deploy em nuvem via Docker (veja o passo a passo detalhado em [`docs/DEPLOY_GUIDE.md`](./docs/DEPLOY_GUIDE.md)):
- **Serviço Principal (`Dockerfile` na raiz):** build multi-stage Gradle + runtime `eclipse-temurin:21-jre-alpine` (usuário não-root, `-Xmx512m`) conectado ao PostgreSQL via `DATABASE_URL`. Se `INTERNAL_SERVICE_SECRET` / `VIDEO_EXTRACTOR_URL` não estiverem definidos em produção, o app sobe normalmente com degradação graciosa na aba de vídeo.
- **Microsserviço de Vídeos (`ChefBot_Telegram/video-extractor/Dockerfile`):** pode ser deployado como um segundo Web Service Docker no Render (respeitando `${PORT:-8001}`) e conectado via `VIDEO_EXTRACTOR_URL` e `INTERNAL_SERVICE_SECRET`.

---

## 👤 Autor

Desenvolvido por **[Bruno Oliveira](https://github.com/Brunooliveira808)**.
