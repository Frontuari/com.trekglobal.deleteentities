# Guía DBA PostgreSQL 18 — Optimización para Borrado Masivo en Cascada (iDempiere 12)

Este documento detalla los ajustes recomendados en **PostgreSQL 18** para acelerar el proceso de **Cascade Delete Entities** (`com.trekglobal.deleteEntities`), cubriendo tanto la **configuración permanente** (`postgresql.conf` / `ALTER SYSTEM`) como la **aplicación temporal inmediata en caliente desde SQL** sin reiniciar el motor.

---

## Resumen de Parámetros y Contexto de Aplicación

En PostgreSQL 18 es fundamental distinguir el contexto (`pg_settings.context`) de cada parámetro:

| Parámetro | Valor Recomendado | Contexto PG 18 | ¿Aplica sin reiniciar? | Impacto en el Borrado |
| :--- | :--- | :--- | :---: | :--- |
| `io_method` | `'io_uring'` *(Linux)* / `'worker'` | `postmaster` | No (requiere restart) | Nuevo motor Async I/O de PG 18; acelera 1.5x–3x *Seq Scans*, *Bitmap Scans* y `VACUUM`. |
| `max_locks_per_transaction` | `256` *(default: 64)* | `postmaster` | No (requiere restart) | Evita `out of shared memory` al bloquear cientos de tablas e índices en una sola `Trx`. |
| `effective_io_concurrency` | `256` *(NVMe/SSD)* | `user` | **Sí** (`pg_reload_conf` / `SET`) | Maximiza lecturas concurrentes asíncronas en escaneos de tablas grandes. |
| `maintenance_io_concurrency` | `256` *(NVMe/SSD)* | `user` | **Sí** (`pg_reload_conf` / `SET`) | Acelera la lectura de páginas sucias durante el `VACUUM (ANALYZE)` post-borrado. |
| `max_wal_size` | `'8GB'` – `'16GB'` | `sighup` | **Sí** (`pg_reload_conf`) | Evita tormentas de *checkpoints* forzados al generar alto volumen de WAL por `DELETE`/`UPDATE`. |
| `min_wal_size` | `'2GB'` | `sighup` | **Sí** (`pg_reload_conf`) | Mantiene segmentos WAL pre-asignados para picos de escritura. |
| `checkpoint_timeout` | `'15min'` – `'30min'` | `sighup` | **Sí** (`pg_reload_conf`) | Espacia los *checkpoints* durante limpiezas prolongadas. |
| `checkpoint_completion_target` | `0.9` | `sighup` | **Sí** (`pg_reload_conf`) | Suaviza el volcado de buffers sucios a disco evitando bloqueos de I/O. |
| `wal_compression` | `'lz4'` o `'zstd'` | `sighup` | **Sí** (`pg_reload_conf`) | Comprime *Full Page Writes* en el WAL, reduciendo drásticamente el I/O de escritura. |
| `work_mem` | `'32MB'` global / `'256MB'` local | `user` | **Sí** (`SET LOCAL`) | Evita volcado a disco (*temp files*) en los *Hash Semi-Join* de cláusulas `EXISTS`. |
| `maintenance_work_mem` | `'1GB'` – `'2GB'` | `user` | **Sí** (`SET` / `pg_reload_conf`) | Permite limpiar millones de *dead tuples* en una sola pasada de `VACUUM`. |
| `synchronous_commit` | `'off'` *(solo en limpieza)* | `user` | **Sí** (`SET LOCAL`) | Elimina la espera de `fsync` del WAL al confirmar sin comprometer la integridad ante caídas. |

> **Nota sobre lo que ya automatiza el plugin**:
> Al ejecutar el borrado en PostgreSQL, [`WDelete`](src/org/adempiere/webui/apps/form/WDelete.java) aplica automáticamente dentro de la transacción `SET LOCAL work_mem = '256MB'`, `SET LOCAL maintenance_work_mem = '512MB'` y (cuando no es *Dry Run*) `SET LOCAL synchronous_commit = off`, además de ofrecer la casilla **`VACUUM ANALYZE`** para compactar espacio muerto y actualizar estadísticas inmediatamente después del `COMMIT`.

---

## 1. Configuración Permanente (`postgresql.conf`)

Ideal para servidores dedicados a iDempiere sobre almacenamiento SSD/NVMe y Linux (kernel >= 5.10 con soporte `io_uring`).

### 1.1 Edición directa en `postgresql.conf`

Agregar o ajustar en `postgresql.conf` (típicamente `/etc/postgresql/18/main/postgresql.conf` o `$PGDATA/postgresql.conf`):

```ini
# -----------------------------------------------------------------------------
# PostgreSQL 18 - Asynchronous I/O (AIO) & Almacenamiento NVMe/SSD
# -----------------------------------------------------------------------------
io_method = 'io_uring'                  # Usar 'worker' si el contenedor/OS bloquea io_uring
effective_io_concurrency = 256
maintenance_io_concurrency = 256

# -----------------------------------------------------------------------------
# Bloqueos Transaccionales (crítico para esquemas ERP con >1.000 tablas)
# -----------------------------------------------------------------------------
max_locks_per_transaction = 256

# -----------------------------------------------------------------------------
# WAL y Checkpoints para cargas masivas (DELETE / UPDATE / Importaciones)
# -----------------------------------------------------------------------------
max_wal_size = '8GB'
min_wal_size = '2GB'
checkpoint_timeout = '15min'
checkpoint_completion_target = 0.9
wal_compression = 'lz4'                 # 'lz4' o 'zstd' si PostgreSQL fue compilado con soporte

# -----------------------------------------------------------------------------
# Memoria de Trabajo y Mantenimiento (ajustar según RAM total del servidor)
# Ejemplo dimensionado para servidor con 16 GB - 32 GB de RAM:
# -----------------------------------------------------------------------------
work_mem = '32MB'                       # Moderado globalmente; el plugin sube a 256MB con SET LOCAL
maintenance_work_mem = '1GB'
autovacuum_work_mem = '512MB'
autovacuum_vacuum_cost_limit = 2000
```

### 1.2 Equivalente permanente desde SQL (`ALTER SYSTEM`)

Si prefieres escribir los cambios permanentes en `postgresql.auto.conf` desde SQL (como `postgres` / superusuario):

```sql
-- Parámetros que requieren reinicio (contexto postmaster)
ALTER SYSTEM SET io_method = 'io_uring';
ALTER SYSTEM SET max_locks_per_transaction = 256;

-- Parámetros recargables en caliente (contexto sighup / user)
ALTER SYSTEM SET effective_io_concurrency = 256;
ALTER SYSTEM SET maintenance_io_concurrency = 256;
ALTER SYSTEM SET max_wal_size = '8GB';
ALTER SYSTEM SET min_wal_size = '2GB';
ALTER SYSTEM SET checkpoint_timeout = '15min';
ALTER SYSTEM SET checkpoint_completion_target = 0.9;
ALTER SYSTEM SET wal_compression = 'lz4';
ALTER SYSTEM SET work_mem = '32MB';
ALTER SYSTEM SET maintenance_work_mem = '1GB';
ALTER SYSTEM SET autovacuum_work_mem = '512MB';
ALTER SYSTEM SET autovacuum_vacuum_cost_limit = 2000;

SELECT pg_reload_conf();
```

Como `io_method` y `max_locks_per_transaction` son de contexto `postmaster`, debes programar un reinicio del servicio para que entren en vigor:

```bash
sudo systemctl restart postgresql@18-main
# o según la distribución:
sudo systemctl restart postgresql-18
```

Verifica después del reinicio que ningún parámetro quede pendiente:

```sql
SELECT name, setting, unit, context, pending_restart
FROM pg_settings
WHERE name IN (
    'io_method',
    'max_locks_per_transaction',
    'effective_io_concurrency',
    'maintenance_io_concurrency',
    'max_wal_size',
    'checkpoint_timeout',
    'wal_compression',
    'work_mem',
    'maintenance_work_mem'
);
```

---

## 2. Configuración Temporal (Inmediata en Caliente desde SQL, Sin Reiniciar)

Cuando necesitas ejecutar una limpieza pesada **ahora mismo** en un servidor que **no puedes reiniciar**, ejecuta los bloques siguientes desde `psql` o DBeaver antes de abrir el formulario en iDempiere.

### 2.1 Activar modo de limpieza masiva en caliente (Global + Base de Datos iDempiere)

```sql
-- 1. Ajustes globales de WAL, Checkpoints e I/O que aplican INMEDIATAMENTE sin reinicio:
ALTER SYSTEM SET max_wal_size = '16GB';
ALTER SYSTEM SET min_wal_size = '2GB';
ALTER SYSTEM SET checkpoint_timeout = '30min';
ALTER SYSTEM SET checkpoint_completion_target = 0.9;
ALTER SYSTEM SET wal_compression = 'lz4';
ALTER SYSTEM SET effective_io_concurrency = 256;
ALTER SYSTEM SET maintenance_io_concurrency = 256;
ALTER SYSTEM SET maintenance_work_mem = '2GB';
ALTER SYSTEM SET vacuum_cost_delay = 0;

-- Recargar configuración inmediatamente en todos los procesos de PostgreSQL 18:
SELECT pg_reload_conf();

-- 2. Ajustes específicos para las conexiones del pool de iDempiere (reemplaza 'idempiere' por el nombre real de tu BD):
ALTER DATABASE idempiere SET work_mem = '256MB';
ALTER DATABASE idempiere SET maintenance_work_mem = '2GB';
ALTER DATABASE idempiere SET effective_io_concurrency = 256;
ALTER DATABASE idempiere SET maintenance_io_concurrency = 256;
```

> **Nota sobre el Pool HikariCP de iDempiere**: `ALTER SYSTEM ...` + `SELECT pg_reload_conf()` actualiza al instante incluso las conexiones ya abiertas en el pool de iDempiere (siempre que la sesión no haya sobreescrito el parámetro manualmente).

### 2.2 Revertir los ajustes temporales al terminar la limpieza

Una vez finalizado el borrado en cascada y el `VACUUM (ANALYZE)`, restaura los valores normales sin reiniciar:

```sql
-- 1. Revertir ajustes a nivel de base de datos:
ALTER DATABASE idempiere RESET work_mem;
ALTER DATABASE idempiere RESET maintenance_work_mem;
ALTER DATABASE idempiere RESET effective_io_concurrency;
ALTER DATABASE idempiere RESET maintenance_io_concurrency;

-- 2. Revertir (o bajar a valores de operación diaria) en postgresql.auto.conf:
ALTER SYSTEM RESET max_wal_size;
ALTER SYSTEM RESET min_wal_size;
ALTER SYSTEM RESET checkpoint_timeout;
ALTER SYSTEM RESET maintenance_work_mem;
ALTER SYSTEM RESET vacuum_cost_delay;

SELECT pg_reload_conf();
```

### 2.3 Aplicación inmediata únicamente en una sesión SQL interactiva (`psql` / DBeaver)

Si vas a ejecutar operaciones manuales o `VACUUM` desde una consola SQL concreta sin alterar el resto del servidor:

```sql
-- Aplican de inmediato solo a la conexión actual:
SET work_mem = '512MB';
SET maintenance_work_mem = '2GB';
SET synchronous_commit = off;
SET effective_io_concurrency = 256;
SET maintenance_io_concurrency = 256;
SET vacuum_cost_delay = 0;
```

---

## 3. Optimización de Esquema iDempiere: Detectar FKs sin Índice antes del Borrado

En iDempiere, la causa más frecuente de lentitud extrema al borrar maestros o documentos (`C_BPartner`, `M_Product`, `C_Order`, `C_Invoice`, `C_Payment`, `AD_User`, `C_ValidCombination`) son las **claves foráneas cuyas columnas hijas no tienen índice**, obligando a PostgreSQL a realizar *Sequential Scans* repetitivos desde los triggers internos de integridad referencial.

Aunque **PostgreSQL 18 incorpora *B-Tree Skip Scan*** (aprovechando índices compuestos existentes donde la columna FK no es la primera), las columnas que no aparecen en **ningún** índice siguen provocando lecturas completas de tabla.

Ejecuta esta consulta diagnóstica para listar las tablas con más filas que referencian a tablas clave sin ningún índice:

```sql
WITH fk_cols AS (
    SELECT
        con.conname AS constraint_name,
        ns.nspname AS schema_name,
        child.relname AS child_table,
        child.reltuples::bigint AS estimated_rows,
        parent.relname AS parent_table,
        att.attname AS fk_column,
        con.conrelid,
        att.attnum
    FROM pg_constraint con
    JOIN pg_class child ON child.oid = con.conrelid
    JOIN pg_namespace ns ON ns.oid = child.relnamespace
    JOIN pg_class parent ON parent.oid = con.confrelid
    JOIN LATERAL unnest(con.conkey) AS k(attnum) ON true
    JOIN pg_attribute att ON att.attrelid = con.conrelid AND att.attnum = k.attnum
    WHERE con.contype = 'f'
      AND ns.nspname = 'adempiere'
)
SELECT
    fk.parent_table,
    fk.child_table,
    fk.fk_column,
    fk.estimated_rows,
    format(
        'CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_tmp_%s_%s ON %I.%I (%I);',
        left(fk.child_table, 22),
        left(fk.fk_column, 22),
        fk.schema_name,
        fk.child_table,
        fk.fk_column
    ) AS create_index_sql
FROM fk_cols fk
WHERE fk.estimated_rows > 10000
  AND NOT EXISTS (
      -- En PG 18, B-Tree Skip Scan puede aprovechar índices donde la columna FK esté presente;
      -- para máxima velocidad en triggers RI se verifica si existe como columna líder:
      SELECT 1
      FROM pg_index idx
      WHERE idx.indrelid = fk.conrelid
        AND idx.indisvalid
        AND idx.indkey[0] = fk.attnum
  )
ORDER BY fk.estimated_rows DESC, fk.parent_table, fk.child_table;
```

En bases de datos de varios millones de registros, ejecutar las sentencias `CREATE INDEX CONCURRENTLY` arrojadas por esa consulta sobre las tablas con `estimated_rows > 100000` antes de la limpieza suele reducir tiempos de horas a pocos segundos.
