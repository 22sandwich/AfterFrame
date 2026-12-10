<div align="center">

# AfterFrame

**Un diario privado de cine y series por invitación, con recomendaciones de IA personalizadas y explicables.**

[English](README.md) · [简体中文](README.zh-CN.md) · **Español** · [日本語](README.ja.md)

En línea: [afterframefilm.com](https://afterframefilm.com)

</div>

---

## Acerca del proyecto

AfterFrame es un espacio privado por invitación pensado para un pequeño círculo de amistades que desean registrar lo que ven, crear listas compartidas, explorar directores y recibir recomendaciones de IA con explicaciones claras — sin redes públicas ni algoritmos ruidosos.

Los registros personales, calificaciones de media estrella (0.5–5.0) y notas privadas son **privados por defecto**. Las funciones sociales como la selección en pareja (Movie Match) y la compatibilidad de gustos requieren consentimiento mutuo.

## Características principales

- **Catálogo de ~100,000 títulos en 4 categorías** — ~50,000 películas, 28,000 series de TV, 14,000 animes y 8,000 documentales con títulos multilingües, alias de directores, calificaciones de IMDb, pósters y retratos de TMDB, y seguimiento por temporada y episodio.
- **Búsqueda global y muro de pósters responsivo** — Busca en todo el catálogo a la vez con filtros por categoría, ordenamiento minimalista (Más recientes, Mejor calificadas con IMDb bayesiano, Más populares) y cuadrícula de 6 columnas en escritorio / 2 columnas en móvil.
- **Mi biblioteca y seguimiento de series** — Estados `Vista`, `Pendiente`, `Viendo` y `Abandonada`, avance por temporada/episodio, calificaciones de 0.5 a 5.0 estrellas, notas privadas y cambio rápido entre vista de cuadrícula y lista.
- **Recomendaciones de IA explicables** — Recuperación determinista híbrida + perfiles de gusto separados por categoría + interpretación de intención, reordenamiento y explicaciones multilingües con OpenAI, con caché por categoría, límites de cuota diaria y respaldo determinista.
- **Funciones sociales privadas**
  - **Listas compartidas (Collections)** — Listas colaborativas con 4 pestañas de categoría, paginación, vista cuadrícula/lista y reordenamiento mediante arrastrar y soltar.
  - **Selección en pareja (Movie Match)** — Recomendaciones conjuntas con consentimiento bilateral en las 4 categorías, sugerencias iniciales instantáneas sin costo de IA y campo opcional de ambiente.
  - **Compatibilidad de gustos** — Comparación por categoría (calificaciones compartidas, géneros, directores y décadas) sin exponer notas privadas.
  - **ADN Cinematográfico y Cuadrícula 3×3** — Perfil de gustos generado por IA (exclusivo de cine) y exportación de cuadrícula 3×3 en PNG desde el navegador.
- **Acceso por invitación e interfaz trilingüe** — Códigos de invitación de un solo uso con hash, permisos delegables de invitación para miembros, consola de administración con auditoría y localización completa en **English / 简体中文 / Español (MX)**.

## Stack tecnológico

| Capa | Tecnología |
| --- | --- |
| Frontend | React, TypeScript, Vite |
| Backend | Java 21, Spring Boot, Spring Security (monolito modular) |
| Base de datos | PostgreSQL, Flyway (36 migraciones), Spring `JdbcClient` |
| IA | OpenAI API (interpretación de consultas, reordenamiento, explicaciones y ADN Cinematográfico) |
| Despliegue | Railway (`web`, `api`, PostgreSQL) + GitHub Actions CI |

## Desarrollo local

Consulta [docs/local-development.md](docs/local-development.md) para la configuración detallada.

```bash
# 1. Iniciar PostgreSQL local
docker compose up -d --wait postgres

# 2. Compilar y verificar el backend (desde backend/)
./mvnw -B -ntp clean verify        # Windows: .\mvnw.cmd -B -ntp clean verify

# 3. Instalar dependencias e iniciar el frontend (desde frontend/)
npm ci
npm run dev
```

## Documentación

- [Índice de requisitos](docs/README.md) — Estructura documental y registro de decisiones
- [Carta del proyecto](docs/01-project-charter.md) — Propósito y alcance
- [Requisitos del producto](docs/02-product-requirements.md) — Requisitos funcionales y reglas de privacidad
- [Arquitectura y datos](docs/03-architecture-and-data.md) — Límites técnicos y modelo de datos
- [Entrega y aceptación](docs/04-delivery-and-acceptance.md) — Hitos y criterios de aceptación
- [Fuentes de datos y cumplimiento](docs/05-data-sources-and-compliance.md) — Atribución y gobernanza de datos

## Atribución

Datos de calificación de [IMDb](https://www.imdb.com/). Este producto utiliza la API de [TMDB](https://www.themoviedb.org/), pero no está respaldado ni certificado por TMDB. Los metadatos estructurados hacen referencia a [Wikidata](https://www.wikidata.org/).
