# Cascade Delete Entities (`com.trekglobal.deleteEntities`)

## 1. Identificación del Bundle

| Atributo | Valor |
|---|---|
| **Nombre Comercial** | Cascade Delete Entities — Herramienta de Borrado Masivo en Cascada de Entidades / Compañías |
| **Nombre Técnico (`Bundle-SymbolicName`)** | `com.trekglobal.deleteEntities;singleton:=true` |
| **Versión Actual** | `12.0.0.qualifier` (`MANIFEST.MF`) |
| **Proveedor (`Bundle-Vendor`)** | Frontuari, C.A. (<https://frontuari.net>), TrekGlobal QSS *(basado en contribución original de ADAXA / Paul Bowden y Dirk Niemeyer)* |
| **Activador (`Bundle-Activator`)** | `org.adempiere.plugin.utils.Incremental2PackActivator` (`Bundle-ActivationPolicy: lazy`) |
| **Compatibilidad Verificada** | iDempiere v12, Java 17 (`JavaSE-17`), Apache Felix / Equinox OSGi, ZK Web UI, PostgreSQL / Oracle *(optimizaciones dedicadas para PostgreSQL 18)* |
| **Sistema de Compilación** | Eclipse PDE (`build.properties` / `.project` — sin `pom.xml`) |
| **Licencia** | GNU General Public License v2 (GPL-2.0) |

**Propósito Ejecutivo:**  
`com.trekglobal.deleteEntities` provee un formulario administrativo de nivel Sistema (**Cascade Delete Entities**, `org.compiere.apps.form.VDelete` implementado por `WDelete`) para ejecutar **borrados masivos en cascada** de transacciones, tablas específicas o compañías completas (`AD_Client_ID`) en iDempiere v12 manteniendo la integridad referencial. La versión adaptada por Frontuari para iDempiere v12 y Java 17 incorpora construcción optimizada del grafo de claves foráneas, modo de prueba sin persistencia (*Dry Run*), ejecución asíncrona en segundo plano con timeout de 24 horas y bloqueo de concurrencia, ajuste automático de sesión PostgreSQL (`work_mem`, `maintenance_work_mem`, `synchronous_commit`), mantenimiento post-borrado `VACUUM (ANALYZE)` y notificación al usuario vía Nota (`AD_Note`), correo y *Server Push* ZK.

---

## 2. Valor Funcional sobre iDempiere ERP

### Problemas de Negocio que Resuelve
- **Limpieza de transacciones y saneamiento de ambientes (QA / Migración / Go-Live):** Permite depurar masivamente documentos transaccionales (facturas, órdenes, pagos, entregas, asientos, inventario, etc.) o eliminar una compañía completa (`AD_Client_ID`) respetando automáticamente el árbol de claves foráneas del Diccionario de Aplicación y de la base de datos.
- **Borrado seguro con simulación previa (*Dry Run*):** Ejecuta el árbol completo de borrado/anulación de referencias dentro de una transacción con *rollback* garantizado para validar previamente conflictos de restricciones y tiempos de ejecución antes de confirmar (`commit`).
- **Prevención de timeouts HTTP y degradación de rendimiento:** Desacopla el borrado pesado en un hilo asíncrono en segundo plano (`CascadeDeleteJob`, hasta 24 horas de transacción), evita ejecuciones simultáneas duplicadas (`ProcessAlreadyRunning`), ajusta parámetros de sesión en PostgreSQL (`SET LOCAL work_mem`, `maintenance_work_mem`, `synchronous_commit = off` con *savepoints* de respaldo) y ejecuta opcionalmente `VACUUM (ANALYZE)` sobre las tablas modificadas tras el `commit`.

### Flujos Operativos Estándar Modificados o Extendidos
- **Formulario administrativo de Sistema:** Incorpora el formulario `Cascade Delete Entitites` (`AD_Form`, `AccessLevel = 4` — *System Only*) bajo el menú de iDempiere sin modificar tablas, modelos ni procesos transaccionales estándar.
- **Integridad de referencias opcionales vs obligatorias (`DeleteEntitiesModel`):** Para enlaces obligatorios (`mandatoryLink = true`) elimina los registros dependientes (`DELETE`); para enlaces opcionales (`mandatoryLink = false`) nulifica la columna foránea (`UPDATE ... SET col = NULL`).

---

## 3. Arquitectura y Estructura del Plugin

### Estructura Real de Directorios y Paquetes (3 clases Java)

```text
com.trekglobal.deleteentities/
├── README.md                                                                # Documentación técnica del plugin
├── POSTGRESQL_18_TUNING.md                                                  # Guía DBA de tuning PostgreSQL 18 para borrados masivos
├── doc/                                                                     # Documentación funcional versionada
│   └── com.trekglobal.deleteEntities_v1.0.0.md
├── META-INF/
│   ├── MANIFEST.MF                                                          # Metadatos OSGi (JavaSE-17, Incremental2PackActivator)
│   ├── 2Pack_2.1.0.zip                                                      # Formulario, Menú y Mensaje DeleteSuccess
│   └── p2.inf                                                               # Metadatos Eclipse p2
├── OSGI-INF/
│   └── com.trekglobal.deleteEntities.factory.MyZkFormFactory.xml            # Componente DS IFormFactory (ranking 10)
├── PackOut/                                                                 # Fuentes XML del 2Pack
│   ├── dict/PackOut.xml
│   └── doc/com.trekglobal.deleteEntitiesDoc.xml
├── PackOutDefinition.zip                                                    # Definición histórica PackOut
├── build.properties                                                         # Configuración de compilación Eclipse PDE (JavaSE-17)
└── src/
    ├── com/trekglobal/deleteEntities/factory/
    │   └── MyZkFormFactory.java       (44 líneas)                           # AnnotationBasedFormFactory sobre org.adempiere.webui.apps.form
    └── org/adempiere/
        ├── util/
        │   └── DeleteEntitiesModel.java                                     # Nodo del árbol de dependencias (DELETE vs SET NULL)
        └── webui/apps/form/
            └── WDelete.java           (1220 líneas)                         # Formulario ZK @Form("org.compiere.apps.form.VDelete") y motor asíncrono
```

### Componentes OSGi Registrados (`OSGI-INF/*.xml` y `MANIFEST.MF`)

| Archivo / Origen | Clase Java | Servicio / Punto de Extensión | Ranking | Detalle de Registro |
|---|---|---|---|---|
| `MANIFEST.MF` | `org.adempiere.plugin.utils.Incremental2PackActivator` | `Bundle-Activator` | N/A | Aplica automáticamente `META-INF/2Pack_2.1.0.zip` al arrancar el bundle. |
| `OSGI-INF/com.trekglobal.deleteEntities.factory.MyZkFormFactory.xml` | `com.trekglobal.deleteEntities.factory.MyZkFormFactory` | `org.adempiere.webui.factory.IFormFactory` | `10` | `AnnotationBasedFormFactory` (`immediate="true"`) que escanea `org.adempiere.webui.apps.form` y registra `WDelete` (`@Form(name = "org.compiere.apps.form.VDelete")`). |

### Tablas y Columnas
Este plugin **no crea ni modifica tablas ni columnas** en la base de datos. Únicamente añade en el Diccionario de Aplicación (`2Pack_2.1.0.zip`):
- `AD_Form`: `Cascade Delete Entitites` (`org.compiere.apps.form.VDelete`, `AccessLevel = 4`).
- `AD_Menu`: `Cascade Delete Entitites` (`Action = X`).
- `AD_Message`: `DeleteSuccess` (*Records Successfully Deleted*).

#### Observaciones de Auditoría Técnica (Evidencia en Código)
1. **Error tipográfico histórico en `2Pack_2.1.0.zip`:** El nombre de menú y formulario en `AD_Menu` / `AD_Form` aparece escrito como `"Cascade Delete Entitites"`.
2. **Sin descriptor Maven (`pom.xml`):** El proyecto está configurado como plugin **Eclipse PDE** puro (`build.properties` con `output.. = bin/` y `jre.compilation.profile = JavaSE-17`).
3. **Optimizaciones específicas PostgreSQL:** `WDelete.configurePostgresTransaction()` aplica `SET LOCAL work_mem = '256MB'`, `maintenance_work_mem = '512MB'` y `synchronous_commit = off` protegidos con `Savepoint` (de modo que se omiten de forma segura en Oracle o si no se dispone de permiso); `runVacuumAnalyze()` ejecuta `VACUUM (ANALYZE)` validando nombres de tabla contra el patrón `^[A-Za-z_][A-Za-z0-9_]*$`.

---

## 4. Variables del Sistema (`MSysConfig`)

Este plugin no define ni requiere variables de configuración en `MSysConfig`.

*(Para ajuste de rendimiento a nivel de motor de base de datos PostgreSQL 18, consultar la guía complementaria [POSTGRESQL_18_TUNING.md](POSTGRESQL_18_TUNING.md) incluida en la raíz del repositorio).*

---

## 5. Compilación y Empaquetado (Build)

Este proyecto **no utiliza Maven/Tycho** (`pom.xml` inexistente); se compila y empaqueta mediante **Eclipse PDE** sobre el workspace de iDempiere v12:

### Pasos de Exportación desde Eclipse PDE
1. Importar el proyecto `com.trekglobal.deleteentities` en Eclipse junto al Target Platform de iDempiere v12 (`JavaSE-17`).
2. Verificar en *Build Path* y *Plug-in Manifest Editor* (`MANIFEST.MF` / `build.properties`) que se incluyan `META-INF/`, `OSGI-INF/` y `.`.
3. Hacer clic derecho sobre el proyecto → **Export...** → **Plug-in Development** → **Deployable plug-ins and fragments**.
4. Seleccionar `com.trekglobal.deleteEntities`, elegir el directorio destino (ej. `/tmp/export-plugins`) y finalizar.

### Artefactos Generados
- **Bundle OSGi generado por Eclipse PDE:** `<directorio_destino>/plugins/com.trekglobal.deleteEntities_12.0.0.<YYYYMMDDHHMM>.jar`
- **Artefacto `2Pack` embebido:** `META-INF/2Pack_2.1.0.zip` (aplicado automáticamente al iniciar el bundle por `Incremental2PackActivator`).

---

## 6. Guía de Instalación y Despliegue en iDempiere v12

> **Advertencia Operativa:** Esta herramienta ejecuta **eliminaciones físicas irreversibles** en la base de datos. Instálela preferiblemente solo durante ventanas de mantenimiento o saneamiento y **realice siempre un respaldo completo de la base de datos** antes de utilizarla.

### Dependencias Previas
- **Bundles requeridos (`Require-Bundle`):** `org.adempiere.base`, `org.adempiere.plugin.utils`, `org.adempiere.ui`, `org.adempiere.ui.zk` y bundles ZK (`zcommon`, `zel`, `zhtml`, `zk`, `zkbind`, `zkplus`, `zul`, `zweb`).
- **Paquetes importados (`Import-Package`):** `org.osgi.framework`, `org.osgi.service.component`, `org.osgi.service.component.annotations` (opcional).
- No requiere otros plugins de Frontuari.

### Método A: Consola Web Apache Felix (`/osgi/system/console/bundles`)
1. Acceder a `https://<servidor>:<puerto>/osgi/system/console/bundles`.
2. Pulsar **Install/Update...**, cargar el `.jar` exportado (`com.trekglobal.deleteEntities_12.0.0.<timestamp>.jar`), marcar **Start Bundle** (y **Refresh Packages** en actualizaciones) y confirmar.
3. Confirmar que `com.trekglobal.deleteEntities` pase a estado **`Active`**.
4. Verificar en `idempiere.log` o en `AD_Package_Imp` la aplicación exitosa de `META-INF/2Pack_2.1.0.zip`.
5. Ejecutar **Role Access Update** (como `System Administrator`) y **Cache Reset**.

### Método B: Línea de Comandos (OSGi Telnet Console — `telnet localhost 12612`)

```bash
# 1. Conectar a la consola OSGi
telnet localhost 12612

# 2. Instalar el bundle exportado desde Eclipse PDE
install file:///ruta/a/plugins/com.trekglobal.deleteEntities_12.0.0.<timestamp>.jar

# 3. Consultar el ID asignado
ss com.trekglobal.deleteEntities

# 4. Iniciar el bundle (dispara Incremental2PackActivator y aplica META-INF/2Pack_2.1.0.zip)
start <bundle_id>

# 5. En actualizaciones, refrescar paquetes
refresh <bundle_id>

# 6. Verificar dependencias y componente DS (MyZkFormFactory)
diag <bundle_id>
scr:list | grep deleteEntities
```

**Orden de aplicación de `2Pack`:**  
`META-INF/2Pack_2.1.0.zip` se aplica automáticamente **al iniciar el bundle (`start <bundle_id>`)** vía `Incremental2PackActivator`. Una vez aplicado, iniciar sesión con el rol **`System Administrator`** para acceder al menú **Cascade Delete Entitites**.
