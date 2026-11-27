# Documentación Funcional — Cascade Delete Entities (`com.trekglobal.deleteEntities`)

## 1. Control de Versiones del Documento

| Versión | Fecha | Autor | Descripción de Cambios |
|---|---|---|---|
| `v1.0.0` | `2026-11-27` | Frontuari, C.A. | Emisión inicial de la documentación funcional de `com.trekglobal.deleteEntities` (`12.0.0.qualifier`) para iDempiere v12, basada en auditoría de `WDelete`, `DeleteEntitiesModel`, `MyZkFormFactory`, `2Pack_2.1.0.zip` y `POSTGRESQL_18_TUNING.md`. |

---

## 2. Alcance Funcional y Casos de Uso

El plugin **`com.trekglobal.deleteEntities`** incorpora la herramienta administrativa **Cascade Delete Entities**, orientada a administradores del sistema y consultores técnicos/DBA para eliminar masivamente datos de una compañía (`AD_Client_ID`) en iDempiere v12 respetando las relaciones de claves foráneas.

### Casos de Uso Principales
1. **Limpieza de Transacciones Previa a Salida en Vivo (*Go-Live*):** Permite purgar todas las tablas transaccionales de prueba (órdenes, facturas, entregas, pagos, inventario, asientos contables, asignaciones, etc.) conservando intactos los maestros y la parametrización del cliente.
2. **Eliminación Selectiva de Entidades Específicas:** Permite seleccionar tablas puntuales (ej. `C_Invoice`, `C_Order`, `M_InOut`, `C_Payment`) y visualizar/eliminar toda su jerarquía dependiente.
3. **Eliminación Completa de una Compañía (`AD_Client`):** Permite borrar íntegramente una compañía de pruebas o entrenamiento (por ejemplo `GardenWorld` o copias clonadas).
4. **Simulación Segura (*Dry Run*) y Mantenimiento Automático (`VACUUM ANALYZE`):** Permite ejecutar el proceso completo en modo simulación (con *rollback* automático) para verificar posibles conflictos de integridad y tiempos, y al confirmar el borrado real, ejecutar `VACUUM (ANALYZE)` en PostgreSQL para recuperar espacio y actualizar estadísticas.

> **Advertencia Crítica:** El borrado definitivo (`Dry Run` desmarcado) realiza eliminaciones físicas irreversibles (`DELETE` / `UPDATE ... SET NULL`) directamente en la base de datos. **Realice siempre un respaldo verificado (*backup*) antes de ejecutar cualquier borrado en producción.**

---

## 3. Prerrequisitos y Parametrización Inicial en iDempiere

### 3.1 Diccionario de Aplicación
Al arrancar el bundle, `META-INF/2Pack_2.1.0.zip` registra automáticamente:
- **Formulario (`AD_Form`):** `Cascade Delete Entitites` (`org.compiere.apps.form.VDelete`, nivel de acceso `4` — *System Only*).
- **Menú (`AD_Menu`):** `Cascade Delete Entitites`.
- **Mensaje (`AD_Message`):** `DeleteSuccess` (*Records Successfully Deleted*).

### 3.2 Variables `MSysConfig`
- Este plugin **no define ni requiere variables en `MSysConfig`**.
- Para optimizar borrados de gran volumen en PostgreSQL 18 (parámetros `io_method`, `max_locks_per_transaction`, `checkpoint_timeout`, etc.), consulte la guía DBA incluida en el repositorio: `POSTGRESQL_18_TUNING.md`.

### 3.3 Permisos y Roles Requeridos
- **Rol Obligatorio:** **`System Administrator`** (`AD_Client_ID = 0`, `AccessLevel = 4`). El formulario no debe exponerse a usuarios funcionales ni a roles de compañía.
- Verificar que el usuario administrador tenga configurado su método de notificación (`AD_User.NotificationType`: *Notice*, *EMail* o *EMail+Notice*) para recibir el resumen al finalizar la tarea en segundo plano.

---

## 4. Manual Operativo Paso a Paso

### Paso 1: Preparación y Respaldo
1. Tomar un respaldo completo de la base de datos (`pg_dump` / snapshot) y verificar que no existan usuarios trabajando sobre la compañía a limpiar.
2. Iniciar sesión en iDempiere con el rol **`System Administrator`**.

### Paso 2: Selección de Compañía y Tablas
1. Abrir en el menú el formulario **Cascade Delete Entitites** (`WDelete`).
2. En el selector **Client (`AD_Client_ID`)**, elegir la compañía sobre la cual se aplicará el borrado.
   - Al elegir la compañía, el formulario carga la tabla seleccionable con las entidades disponibles y calcula en lotes (`BATCH_COUNT_SIZE = 40`) el conteo actual de registros de cada tabla.
3. Seleccionar una o varias tablas en la grilla (por ejemplo, tablas transaccionales específicas o el conjunto deseado). El sistema construye automáticamente el **grafo de claves foráneas** (`getForeignKeyGraph`):
   - Los enlaces obligatorios (`mandatoryLink = true`) ejecutarán **`DELETE`** sobre las tablas hijas.
   - Los enlaces opcionales (`mandatoryLink = false`) ejecutarán **`UPDATE ... SET <columna_fk> = NULL`** para desligar sin perder registros no dependientes.

### Paso 3: Simulación Obligatoria (*Dry Run*)
1. Mantener marcada la casilla **Dry Run (`dryRun`)** *(recomendado siempre antes del borrado definitivo)*.
2. Presionar **OK**. El sistema programará la ejecución asíncrona en segundo plano (`CascadeDeleteJob`, con límite de transacción de hasta **24 horas**) y mostrará el aviso `BackgroundJobScheduled`.
3. Al concluir, el sistema notificará al usuario mediante **Notice (`AD_Note`)**, **Correo Electrónico** (según `NotificationType`) y diálogo en pantalla (*Server Push*) mostrando el resumen de tablas procesadas, registros afectados y duración total, dejando la base de datos **sin cambios** (*rollback* automático).

### Paso 4: Ejecución Definitiva y `VACUUM (ANALYZE)`
1. Confirmada la simulación sin errores, desmarcar **Dry Run (`dryRun`)**.
2. *(Opcional en PostgreSQL)* Marcar **Vacuum Analyze (`vacuumAnalyze`)** para que, inmediatamente después de confirmar el `commit`, se ejecute `VACUUM (ANALYZE)` sobre todas las tablas modificadas.
3. Presionar **OK**. El proceso se ejecutará en segundo plano aplicando ajustes temporales seguros de sesión PostgreSQL (`SET LOCAL work_mem = '256MB'`, `maintenance_work_mem = '512MB'`, `synchronous_commit = off`), confirmando los cambios (`commit`) y enviando el reporte final (`DeleteSuccess`) con la duración y detalle por tabla.
4. Ejecutar **Cache Reset** en iDempiere al finalizar la limpieza.

### Validaciones y Mensajes de Error Comunes (Evidencia en Código)

| Mensaje / Diálogo | Origen | Causa y Solución |
|---|---|---|
| `Select client for cascade delete.` | `WDelete.java` | No se seleccionó una compañía (`AD_Client_ID`) antes de ejecutar. |
| `NoLines` | `WDelete.java` | No hay ninguna tabla marcada en la grilla para borrar. |
| `ParameterError` (*Table or Client cannot be Null.*) | `WDelete.java` | Faltan parámetros obligatorios de tabla o compañía. |
| `ProcessAlreadyRunning` | `WDelete.java` | Ya existe un trabajo de borrado en cascada en ejecución. Espere a que termine antes de lanzar otro (protección contra concurrencia). |
| `DeleteError` | `WDelete.java` | Error SQL o violación de restricción de clave foránea no cubierta (ej. tabla personalizada sin metadato en `AD_Table` o trigger bloqueante). El sistema revierte completamente la transacción y notifica el detalle del error. |

---

## 5. Glosario de Procesos, Reportes y Formatos (JasperReports)

- **Formularios ZK Registrados (1):**
  - `org.adempiere.webui.apps.form.WDelete` (`@Form(name = "org.compiere.apps.form.VDelete")`) — **Cascade Delete Entitites** (borrado en cascada asíncrono con modo *Dry Run*, tuning PostgreSQL y `VACUUM ANALYZE`).
- **Procesos Java (`AD_Process`):** Este plugin **no registra procesos `SvrProcess`**.
- **Reportes y Formatos JasperReports (`.jrxml` / `.jasper`):** Este plugin **no define ni embebe reportes JasperReports**; genera resúmenes HTML/texto entregados por diálogo ZK, Nota (`AD_Note`) y correo electrónico.
