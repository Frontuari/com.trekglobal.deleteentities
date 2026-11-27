/******************************************************************************
 * Product: iDempiere ERP & CRM Smart Business Solution                       *
 * This program is free software; you can redistribute it and/or modify it    *
 * under the terms version 2 of the GNU General Public License as published   *
 * by the Free Software Foundation. This program is distributed in the hope   *
 * that it will be useful, but WITHOUT ANY WARRANTY; without even the implied *
 * warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.           *
 * See the GNU General Public License for more details.                       *
 * You should have received a copy of the GNU General Public License along    *
 * with this program; if not, write to the Free Software Foundation, Inc.,    *
 * 59 Temple Place, Suite 330, Boston, MA 02111-1307 USA.                     *
 *****************************************************************************/
package org.adempiere.webui.apps.form;

import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.regex.Pattern;

import org.adempiere.exceptions.AdempiereException;
import org.adempiere.util.DeleteEntitiesModel;
import org.adempiere.util.ServerContext;
import org.adempiere.webui.component.Combobox;
import org.adempiere.webui.component.ConfirmPanel;
import org.adempiere.webui.component.Grid;
import org.adempiere.webui.component.GridFactory;
import org.adempiere.webui.component.Label;
import org.adempiere.webui.component.ListModelTable;
import org.adempiere.webui.component.ListboxFactory;
import org.adempiere.webui.component.Panel;
import org.adempiere.webui.component.Row;
import org.adempiere.webui.component.Rows;
import org.adempiere.webui.component.WListbox;
import org.adempiere.webui.event.WTableModelEvent;
import org.adempiere.webui.event.WTableModelListener;
import org.adempiere.webui.panel.ADForm;
import org.adempiere.webui.panel.CustomForm;
import org.adempiere.webui.panel.IFormController;
import org.adempiere.webui.session.SessionManager;
import org.adempiere.webui.util.ServerPushTemplate;
import org.adempiere.webui.util.ZKUpdateUtil;
import org.adempiere.webui.window.Dialog;
import org.compiere.Adempiere;
import org.compiere.model.I_AD_Attribute_Value;
import org.compiere.model.I_AD_PInstance_Log;
import org.compiere.model.I_T_Report;
import org.compiere.model.I_T_ReportStatement;
import org.compiere.model.MAccount;
import org.compiere.model.MAttachment;
import org.compiere.model.MAttributeSetInstance;
import org.compiere.model.MChart;
import org.compiere.model.MClient;
import org.compiere.model.MImage;
import org.compiere.model.MLocation;
import org.compiere.model.MLocator;
import org.compiere.model.MNote;
import org.compiere.model.MRefList;
import org.compiere.model.MResourceAssignment;
import org.compiere.model.MTab;
import org.compiere.model.MTable;
import org.compiere.model.MUser;
import org.compiere.model.MWindow;
import org.compiere.model.Query;
import org.compiere.util.CLogger;
import org.compiere.util.DB;
import org.compiere.util.DisplayType;
import org.compiere.util.Env;
import org.compiere.util.Msg;
import org.compiere.util.Trx;
import org.compiere.util.Util;
import org.idempiere.tracking.AuditTraceContext;
import org.idempiere.ui.zk.annotation.Form;
import org.zkoss.zk.ui.Desktop;
import org.zkoss.zk.ui.event.Event;
import org.zkoss.zk.ui.event.EventListener;
import org.zkoss.zk.ui.event.Events;
import org.zkoss.zul.Borderlayout;
import org.zkoss.zul.Checkbox;
import org.zkoss.zul.Comboitem;
import org.zkoss.zul.Div;
import org.zkoss.zul.East;
import org.zkoss.zul.Hlayout;
import org.zkoss.zul.North;
import org.zkoss.zul.South;
import org.zkoss.zul.Tree;
import org.zkoss.zul.Treecell;
import org.zkoss.zul.Treechildren;
import org.zkoss.zul.Treecol;
import org.zkoss.zul.Treecols;
import org.zkoss.zul.Treeitem;
import org.zkoss.zul.Treerow;
import org.zkoss.zul.West;

/**
 * Form controller to cascade delete client entities for selected tables.
 */
@Form(name = "org.compiere.apps.form.VDelete")
public class WDelete implements IFormController, EventListener<Event>, WTableModelListener {

	private static final CLogger log = CLogger.getCLogger(WDelete.class);

	private static final int BATCH_COUNT_SIZE = 40;

	private static final int TRX_TIMEOUT_SECONDS = 24 * 60 * 60;

	private static final int NOTE_TEXT_MAX_LENGTH = 1900;

	private static final int NOTE_REFERENCE_MAX_LENGTH = 60;

	private static final Pattern IDENTIFIER_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

	private static final Map<Integer, String> RUNNING_CLIENT_JOBS = new ConcurrentHashMap<>();

	private static final String ALL_FK_RELATIONS_SQL = """
		SELECT q.foreigntable,
		       q.tablename,
		       q.columnname,
		       q.ismandatory,
		       q.has_client_col
		FROM   (SELECT t.tablename,
		               c.columnname,
		               CASE
		                 WHEN c.ad_reference_id = %d THEN '%s'
		                 WHEN c.ad_reference_id = %d THEN '%s'
		                 WHEN c.ad_reference_id = %d THEN '%s'
		                 WHEN c.ad_reference_id = %d THEN '%s'
		                 WHEN c.ad_reference_id = %d THEN '%s'
		                 WHEN c.ad_reference_id = %d THEN '%s'
		                 WHEN c.ad_reference_id = %d THEN '%s'
		                 WHEN c.ad_reference_id = %d
		                       OR ( c.ad_reference_id = %d
		                            AND c.ad_reference_value_id IS NULL ) THEN CAST(SUBSTR(c.columnname, 1, LENGTH(c.columnname) - 3) AS VARCHAR(40))
		                 WHEN c.ad_reference_id = %d
		                       OR ( c.ad_reference_id = %d
		                            AND c.ad_reference_value_id IS NOT NULL ) THEN tf.tablename
		                 ELSE '?'
		               END AS foreigntable,
		               c.ismandatory,
		               t.loadseq,
		               CASE
		                 WHEN EXISTS (SELECT 1
		                              FROM   ad_column cc
		                              WHERE  cc.ad_table_id = t.ad_table_id
		                                     AND cc.columnname = 'AD_Client_ID'
		                                     AND cc.isactive = 'Y'
		                                     AND cc.columnsql IS NULL) THEN 'Y'
		                 ELSE 'N'
		               END AS has_client_col
		        FROM   ad_column c
		               JOIN ad_table t ON c.ad_table_id = t.ad_table_id
		               JOIN ad_reference r ON r.ad_reference_id = c.ad_reference_id
		               LEFT JOIN ad_ref_table rt ON c.ad_reference_value_id = rt.ad_reference_id
		               LEFT JOIN ad_table tf ON rt.ad_table_id = tf.ad_table_id
		        WHERE  c.ad_reference_id IN ( %d, %d, %d, %d, %d, %d, %d, %d, %d, %d )
		               AND t.isactive = 'Y'
		               AND t.isview = 'N'
		               AND c.isactive = 'Y'
		               AND c.columnsql IS NULL) q
		WHERE  q.foreigntable <> '?'
		ORDER  BY q.foreigntable, q.loadseq DESC, q.tablename
		""".formatted(
			DisplayType.Account, MAccount.Table_Name,
			DisplayType.Assignment, MResourceAssignment.Table_Name,
			DisplayType.Image, MImage.Table_Name,
			DisplayType.Location, MLocation.Table_Name,
			DisplayType.Locator, MLocator.Table_Name,
			DisplayType.PAttribute, MAttributeSetInstance.Table_Name,
			DisplayType.Chart, MChart.Table_Name,
			DisplayType.TableDir, DisplayType.Search,
			DisplayType.Table, DisplayType.Search,
			DisplayType.Table, DisplayType.TableDir, DisplayType.Search,
			DisplayType.Account, DisplayType.Assignment, DisplayType.Image,
			DisplayType.Location, DisplayType.Locator, DisplayType.PAttribute, DisplayType.Chart);

	private record ForeignKeyLink(String tableName, String columnName, boolean mandatory, boolean hasClientColumn) {}

	private record UpdateBatchKey(String tableName, String whereClause) {}

	private record CascadeDeleteJob(
			Properties ctx,
			String externalTraceId,
			int adUserId,
			int sessionClientId,
			int sessionOrgId,
			int targetClientId,
			String targetClientName,
			boolean commit,
			boolean runVacuum,
			String notificationType,
			String formTitle,
			List<DeleteEntitiesModel> orderedOperations,
			WeakReference<Desktop> desktopRef,
			WeakReference<WDelete> controllerRef) {}

	private final CustomForm form = new CustomForm();
	private final Borderlayout mainLayout = new Borderlayout();
	private final Panel parameterPanel = new Panel();
	private final Panel eastPanel = new Panel();
	private final Panel southPanel = new Panel();
	private final Grid parameterLayout = GridFactory.newGridLayout();
	private final Grid southLayout = GridFactory.newGridLayout();
	private final ConfirmPanel confirmPanel = new ConfirmPanel(true);
	private final Label clientLabel = new Label();
	private final Map<String, Integer> clientMap = new HashMap<>();
	private final Map<String, Integer> tableCountMap = new HashMap<>();
	private final Set<String> visitedTables = new HashSet<>();
	private final Hlayout statusBar = new Hlayout();

	private Map<String, List<ForeignKeyLink>> fkGraphCache;
	private Set<Integer> trxTableIdsCache;
	private Combobox clientPick;
	private Tree tree;
	private Treechildren rootTreeChild;
	private Treecols treeCols;
	private Treecol treeCol;
	private Checkbox dryRun;
	private Checkbox vacuumAnalyze;
	private Integer clientId;
	private WListbox m_tableListbox;
	private int m_selected;

	/**
	 * Default constructor
	 */
	public WDelete() {
		Env.setContext(Env.getCtx(), form.getWindowNo(), "IsSOTrx", "Y");
		try {
			dynInit();
			zkInit();
		} catch (Exception e) {
			log.log(Level.SEVERE, "", e);
		}
	}

	private void zkInit() throws Exception {
		form.appendChild(mainLayout);
		ZKUpdateUtil.setWidth(mainLayout, "100%");
		ZKUpdateUtil.setHeight(mainLayout, "100%");
		clientLabel.setText(Msg.translate(Env.getCtx(), MClient.COLUMNNAME_AD_Client_ID));
		dryRun = new Checkbox("Dry Run");
		dryRun.setChecked(true);

		parameterPanel.appendChild(parameterLayout);
		North north = new North();
		north.setStyle("border: none");
		mainLayout.appendChild(north);
		north.appendChild(parameterPanel);
		ZKUpdateUtil.setWidth(parameterLayout, "100%");
		Rows rows = parameterLayout.newRows();
		Row row = rows.newRow();
		row.appendChild(clientLabel.rightAlign());
		ZKUpdateUtil.setHflex(clientPick, "true");
		row.appendChild(clientPick);

		Hlayout optionsLayout = new Hlayout();
		optionsLayout.setSpacing("12px");
		optionsLayout.appendChild(dryRun);
		if (DB.isPostgreSQL()) {
			vacuumAnalyze = new Checkbox("VACUUM ANALYZE");
			vacuumAnalyze.setChecked(true);
			vacuumAnalyze.setDisabled(true);
			optionsLayout.appendChild(vacuumAnalyze);
			dryRun.addEventListener(Events.ON_CHECK, this);
		}
		row.appendChild(optionsLayout);

		West west = new West();
		ZKUpdateUtil.setWidth(west, "50%");
		mainLayout.appendChild(west);
		west.setStyle("border: none");
		west.appendChild(m_tableListbox);
		ZKUpdateUtil.setWidth(m_tableListbox, "99%");
		west.setAutoscroll(true);

		East east = new East();
		ZKUpdateUtil.setWidth(east, "50%");
		mainLayout.appendChild(east);
		east.setStyle("border: 1");
		east.appendChild(eastPanel);
		tree = new Tree();
		ZKUpdateUtil.setWidth(tree, "99%");
		treeCols = new Treecols();
		treeCol = new Treecol("");
		eastPanel.appendChild(tree);
		treeCols.appendChild(treeCol);
		tree.appendChild(treeCols);
		east.setAutoscroll(true);

		rootTreeChild = new Treechildren();
		tree.appendChild(rootTreeChild);

		South south = new South();
		south.appendChild(southPanel);
		southPanel.appendChild(southLayout);
		ZKUpdateUtil.setWidth(southPanel, "100%");
		mainLayout.appendChild(south);
		Rows southRows = southLayout.newRows();
		Row southRow = southRows.newRow();
		southRow.appendChild(statusBar);
		southRow.appendChild(confirmPanel);
		confirmPanel.addActionListener(this);

		clientPick.addEventListener(Events.ON_SELECT, this);
	}

	/**
	 * Dynamic initialization of client selector and table listbox.
	 *
	 * @throws Exception on database error
	 */
	public void dynInit() throws Exception {
		clientPick = new Combobox();

		List<MClient> clients = new Query(Env.getCtx(), MClient.Table_Name,
				MClient.COLUMNNAME_AD_Client_ID + "<>?", null)
				.setParameters(0)
				.setOrderBy(MClient.COLUMNNAME_Name)
				.list();

		for (MClient client : clients) {
			int adClientId = client.getAD_Client_ID();
			String clientName = client.getName();
			clientPick.appendItem(clientName, adClientId);
			clientMap.put(clientName, adClientId);
		}

		m_tableListbox = ListboxFactory.newDataTable();
	}

	private Map<String, List<ForeignKeyLink>> getForeignKeyGraph() {
		if (fkGraphCache != null) {
			return fkGraphCache;
		}
		Map<String, List<ForeignKeyLink>> graph = new HashMap<>();
		PreparedStatement pstmt = null;
		ResultSet rs = null;
		try {
			pstmt = DB.prepareStatement(ALL_FK_RELATIONS_SQL, null);
			rs = pstmt.executeQuery();
			while (rs.next()) {
				String foreignTable = rs.getString(1);
				String tableName = rs.getString(2);
				String columnName = rs.getString(3);
				boolean isMandatory = "Y".equals(rs.getString(4));
				boolean hasClientCol = "Y".equals(rs.getString(5));
				graph.computeIfAbsent(foreignTable, k -> new ArrayList<>())
						.add(new ForeignKeyLink(tableName, columnName, isMandatory, hasClientCol));
			}
		} catch (SQLException e) {
			if (log.isLoggable(Level.INFO))
				log.info(ALL_FK_RELATIONS_SQL);
			throw new AdempiereException("Couldn't load foreign key metadata graph", e);
		} finally {
			DB.close(rs, pstmt);
		}
		fkGraphCache = graph;
		return fkGraphCache;
	}

	private static boolean isSpecialClientTable(String tableName) {
		return switch (tableName) {
			case I_T_Report.Table_Name,
				I_T_ReportStatement.Table_Name,
				I_AD_PInstance_Log.Table_Name,
				I_AD_Attribute_Value.Table_Name -> true;
			default -> false;
		};
	}

	private void createNodes(DeleteEntitiesModel tableData, Treechildren itemChildren) {
		List<ForeignKeyLink> childLinks = getForeignKeyGraph().getOrDefault(tableData.getTableName(), List.of());

		for (ForeignKeyLink link : childLinks) {
			String tableName = link.tableName();
			int count = getCountFromModel(tableName);
			if (count <= 0) {
				if (log.isLoggable(Level.FINE))
					log.fine("No records: " + tableName);
				continue;
			}

			if (visitedTables.contains(tableName)) {
				continue;
			}

			DeleteEntitiesModel data = new DeleteEntitiesModel(tableName, link.mandatory(), tableData.getClientId());
			data.setJoinColumn(link.columnName());

			String existsClause = "EXISTS (SELECT 1 FROM " + tableData.getTableName()
					+ " WHERE " + tableData.getTableName() + "." + tableData.getTableName() + "_ID"
					+ "=" + data.getTableName() + "." + data.getJoinColumn()
					+ " AND " + tableData.getWhereClause() + ")";

			if (link.hasClientColumn() || isSpecialClientTable(tableName)) {
				data.setWhereClause(" " + data.getTableName() + "." + MTable.COLUMNNAME_AD_Client_ID + "=?"
						+ " AND " + existsClause + " ");
			} else {
				data.setWhereClause(" " + existsClause + " ");
			}

			visitedTables.add(tableName);
			Treeitem treeitem = new Treeitem();
			itemChildren.appendChild(treeitem);
			treeitem.setLabel(data.getTableName() + "." + data.getJoinColumn());
			treeitem.setValue(data);
		}

		for (Treeitem node : itemChildren.getItems()) {
			Treeitem rootOfNode = node.getParentItem();
			if (rootOfNode != null && rootOfNode.getParentItem() != null && rootOfNode.getParentItem().equals(node)) {
				log.log(Level.WARNING, "Loop detected, escaping.");
				break;
			}
			DeleteEntitiesModel itemTableData = node.getValue();
			if (itemTableData != null && itemTableData.isMandatoryLink()) {
				Treechildren nodeChild = new Treechildren();
				createNodes(itemTableData, nodeChild);

				if (nodeChild.getItemCount() != 0) {
					node.appendChild(nodeChild);
				}
			}
		}
	}

	@Override
	public void onEvent(Event e) throws Exception {
		String targetId = e.getTarget().getId();
		if (ConfirmPanel.A_CANCEL.equals(targetId)) {
			dispose();
		} else if (e.getTarget().equals(dryRun)) {
			if (vacuumAnalyze != null) {
				vacuumAnalyze.setDisabled(dryRun.isChecked());
			}
		} else if (e.getTarget().equals(clientPick)) {
			Comboitem selectedItem = clientPick.getSelectedItem();
			if (selectedItem != null) {
				Integer selectedClientId = selectedItem.getValue();
				clientId = selectedClientId != null ? selectedClientId : clientMap.get(selectedItem.getLabel());
				if (clientId != null) {
					generateTable(clientId);
				}
			} else {
				clearTree();
				m_selected = 0;
				tableCountMap.clear();
				if (m_tableListbox.getModel() != null) {
					m_tableListbox.getModel().removeTableModelListener(this);
				}
				m_tableListbox.clear();
				statusBar.getChildren().clear();
			}
		} else if (ConfirmPanel.A_OK.equals(targetId)) {
			scheduleCascadeDelete(!dryRun.isChecked());
		}
	}

	private static void configurePostgresTransaction(Trx trx, boolean commit) {
		Connection conn = trx.getConnection();
		if (conn == null) {
			return;
		}
		List<String> sessionStatements = new ArrayList<>(3);
		sessionStatements.add("SET LOCAL work_mem = '256MB'");
		sessionStatements.add("SET LOCAL maintenance_work_mem = '512MB'");
		if (commit) {
			sessionStatements.add("SET LOCAL synchronous_commit = off");
		}
		for (String gucSql : sessionStatements) {
			Savepoint savepoint = null;
			try {
				savepoint = conn.setSavepoint();
				try (Statement stmt = conn.createStatement()) {
					stmt.execute(gucSql);
				}
				conn.releaseSavepoint(savepoint);
			} catch (SQLException ex) {
				if (savepoint != null) {
					try {
						conn.rollback(savepoint);
					} catch (SQLException rollbackEx) {
						log.log(Level.FINE, "Failed to rollback savepoint after GUC tuning", rollbackEx);
					}
				}
				if (log.isLoggable(Level.FINE))
					log.fine("Skipped PostgreSQL session tuning (" + gucSql + "): " + ex.getMessage());
			}
		}
	}

	private static boolean runVacuumAnalyze(Collection<String> modifiedTables) {
		StringJoiner validTables = new StringJoiner(", ");
		int count = 0;
		for (String tableName : modifiedTables) {
			if (tableName != null && IDENTIFIER_PATTERN.matcher(tableName).matches()) {
				validTables.add(tableName);
				count++;
			}
		}
		if (count == 0) {
			return false;
		}
		String vacuumSql = "VACUUM (ANALYZE) " + validTables;
		try (Connection conn = DB.getConnection()) {
			if (conn == null) {
				return false;
			}
			boolean prevAutoCommit = conn.getAutoCommit();
			try {
				if (!prevAutoCommit) {
					conn.setAutoCommit(true);
				}
				try (Statement stmt = conn.createStatement()) {
					stmt.execute(vacuumSql);
				}
				return true;
			} finally {
				if (!prevAutoCommit) {
					conn.setAutoCommit(false);
				}
			}
		} catch (Exception ex) {
			log.log(Level.WARNING, "Post-delete VACUUM (ANALYZE) warning: " + ex.getMessage(), ex);
			return false;
		}
	}

	private static String formatDuration(Duration duration) {
		return "%02d:%02d:%02d.%03d".formatted(
				duration.toHours(),
				duration.toMinutesPart(),
				duration.toSecondsPart(),
				duration.toMillisPart());
	}

	private static Properties createBackgroundContext(Properties uiCtx) {
		Properties bgCtx = new Properties();
		Env.setContext(bgCtx, Env.AD_CLIENT_ID, uiCtx.getProperty(Env.AD_CLIENT_ID));
		Env.setContext(bgCtx, Env.AD_ORG_ID, uiCtx.getProperty(Env.AD_ORG_ID));
		Env.setContext(bgCtx, Env.AD_ROLE_ID, uiCtx.getProperty(Env.AD_ROLE_ID));
		Env.setContext(bgCtx, Env.M_WAREHOUSE_ID, uiCtx.getProperty(Env.M_WAREHOUSE_ID));
		Env.setContext(bgCtx, Env.LANGUAGE, uiCtx.getProperty(Env.LANGUAGE));
		Env.setContext(bgCtx, Env.AD_USER_ID, uiCtx.getProperty(Env.AD_USER_ID));
		Env.setContext(bgCtx, Env.DATE, uiCtx.getProperty(Env.DATE));
		Env.setContext(bgCtx, Env.AD_SESSION_ID, uiCtx.getProperty(Env.AD_SESSION_ID));
		return bgCtx;
	}

	private static String resolveNotificationType(Properties ctx, int adUserId) {
		MUser user = MUser.get(ctx, adUserId);
		String type = user != null ? user.getNotificationType() : null;
		if (Util.isEmpty(type, true) || MUser.NOTIFICATIONTYPE_None.equals(type)) {
			return MUser.NOTIFICATIONTYPE_Notice;
		}
		return type;
	}

	private void scheduleCascadeDelete(boolean commit) {
		if (clientId == null) {
			Dialog.error(form.getWindowNo(), "Error", "Select client for cascade delete.");
			return;
		}

		Deque<DeleteEntitiesModel> stack = new ArrayDeque<>();
		for (Treeitem item : tree.getItems()) {
			DeleteEntitiesModel value = item.getValue();
			if (value != null) {
				stack.push(value);
			}
		}
		if (stack.isEmpty()) {
			Dialog.error(form.getWindowNo(), "Error", Msg.getMsg(Env.getCtx(), "NoLines"));
			return;
		}

		List<DeleteEntitiesModel> orderedOperations = new ArrayList<>(stack.size());
		while (!stack.isEmpty()) {
			orderedOperations.add(stack.pop());
		}

		Properties uiCtx = Env.getCtx();
		int adUserId = Env.getAD_User_ID(uiCtx);
		int sessionClientId = Env.getAD_Client_ID(uiCtx);
		int sessionOrgId = Env.getAD_Org_ID(uiCtx);
		Comboitem selectedItem = clientPick.getSelectedItem();
		String targetClientName = selectedItem != null && !Util.isEmpty(selectedItem.getLabel(), true)
				? selectedItem.getLabel()
				: MClient.get(uiCtx, clientId).getName();
		boolean runVacuum = commit && DB.isPostgreSQL() && vacuumAnalyze != null && vacuumAnalyze.isChecked();
		String notificationType = resolveNotificationType(uiCtx, adUserId);
		String formTitle = !Util.isEmpty(form.getFormName(), true) ? form.getFormName() : "Cascade Delete Entities";
		String modeLabel = commit ? Msg.getCleanMsg(uiCtx, "Delete") : "Dry Run";
		String runningDescription = targetClientName + " (" + modeLabel + ")";

		String existingJob = RUNNING_CLIENT_JOBS.putIfAbsent(clientId, runningDescription);
		if (existingJob != null) {
			Dialog.warn(form.getWindowNo(), "ProcessAlreadyRunning", existingJob);
			return;
		}

		CascadeDeleteJob job = new CascadeDeleteJob(
				createBackgroundContext(uiCtx),
				AuditTraceContext.getExternalTraceId(),
				adUserId,
				sessionClientId,
				sessionOrgId,
				clientId,
				targetClientName,
				commit,
				runVacuum,
				notificationType,
				formTitle,
				List.copyOf(orderedOperations),
				new WeakReference<>(form.getDesktop()),
				new WeakReference<>(this));

		try {
			Adempiere.getThreadPoolExecutor().submit(() -> executeBackgroundJob(job));
		} catch (RuntimeException ex) {
			RUNNING_CLIENT_JOBS.remove(clientId);
			throw ex;
		}

		setStatus();

		String notifName = MRefList.getListName(uiCtx, MUser.NOTIFICATIONTYPE_AD_Reference_ID, notificationType);
		if (Util.isEmpty(notifName, true)) {
			notifName = notificationType;
		}
		String scheduledDetails = new StringBuilder()
				.append(Msg.translate(uiCtx, MClient.COLUMNNAME_AD_Client_ID)).append(": ").append(escapeHtml(targetClientName))
				.append("<br>").append(Msg.translate(uiCtx, "Action")).append(": ").append(escapeHtml(modeLabel))
				.append("<br>").append(Msg.translate(uiCtx, MUser.COLUMNNAME_NotificationType)).append(": ").append(escapeHtml(notifName))
				.toString();

		Dialog.info(form.getWindowNo(), "BackgroundJobScheduled", scheduledDetails);
	}

	private static void executeBackgroundJob(CascadeDeleteJob job) {
		try {
			ServerContext.setCurrentInstance(job.ctx());
			if (!Util.isEmpty(job.externalTraceId())) {
				AuditTraceContext.setExternalTraceId(job.externalTraceId());
			}
			runCascadeDeleteJob(job);
		} catch (Throwable t) {
			log.log(Level.SEVERE, "Unhandled error in background cascade delete job for client " + job.targetClientName(), t);
		} finally {
			RUNNING_CLIENT_JOBS.remove(job.targetClientId());
			ServerContext.dispose();
			AuditTraceContext.clear();
		}
	}

	private static void runCascadeDeleteJob(CascadeDeleteJob job) {
		Properties ctx = job.ctx();
		long startNanos = System.nanoTime();
		int totalTable = 0;
		int totalDelete = 0;
		int totalUpdate = 0;
		boolean error = false;
		String errorMsg = null;
		Set<String> modifiedTables = new LinkedHashSet<>();
		StringBuilder logHtml = new StringBuilder();
		StringBuilder logPlain = new StringBuilder();

		Trx trx = Trx.get(Trx.createTrxName("delete"), true);
		trx.setDisplayName(WDelete.class.getName() + "_executeCascadeDelete");
		trx.setTimeout(TRX_TIMEOUT_SECONDS);
		try {
			if (DB.isPostgreSQL()) {
				configurePostgresTransaction(trx, job.commit());
			}

			List<DeleteEntitiesModel> orderedOperations = job.orderedOperations();
			Map<UpdateBatchKey, Set<String>> groupedUpdates = new LinkedHashMap<>();
			for (DeleteEntitiesModel op : orderedOperations) {
				if (!op.isMandatoryLink() && op.getJoinColumn() != null) {
					UpdateBatchKey key = new UpdateBatchKey(op.getTableName(), op.getWhereClause());
					groupedUpdates.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(op.getJoinColumn());
				}
			}

			Set<String> deletedWithRootClientFilter = new HashSet<>();
			Set<String> executedDeletes = new HashSet<>();
			Set<UpdateBatchKey> executedUpdates = new HashSet<>();

			for (DeleteEntitiesModel tableData : orderedOperations) {
				String tableName = tableData.getTableName();
				if (deletedWithRootClientFilter.contains(tableName)) {
					continue;
				}
				if (tableData.isMandatoryLink()) {
					String deleteKey = tableName + "|" + tableData.getWhereClause();
					if (!executedDeletes.add(deleteKey)) {
						continue;
					}
					int cnt = tableData.delete(trx.getTrxName());
					String rootClause = " " + tableName + "." + MTable.COLUMNNAME_AD_Client_ID + "=?";
					if (rootClause.equals(tableData.getWhereClause())) {
						deletedWithRootClientFilter.add(tableName);
					}
					if (cnt > 0) {
						totalDelete += cnt;
						totalTable++;
						modifiedTables.add(tableName);
						logHtml.append(escapeHtml(tableName)).append(" -").append(cnt).append("<br>");
						logPlain.append(tableName).append(" -").append(cnt).append('\n');
					}
				} else {
					UpdateBatchKey updateKey = new UpdateBatchKey(tableName, tableData.getWhereClause());
					if (!executedUpdates.add(updateKey)) {
						continue;
					}
					Set<String> columns = groupedUpdates.get(updateKey);
					int cnt = tableData.update(trx.getTrxName(), columns);
					if (cnt > 0) {
						totalUpdate += cnt;
						totalTable++;
						modifiedTables.add(tableName);
						logHtml.append(escapeHtml(tableName)).append(" =").append(cnt).append("<br>");
						logPlain.append(tableName).append(" =").append(cnt).append('\n');
					}
				}
			}
			if (job.commit()) {
				trx.commit(true);
			} else {
				trx.rollback(true);
			}
		} catch (Exception ex) {
			error = true;
			errorMsg = !Util.isEmpty(ex.getLocalizedMessage(), true) ? ex.getLocalizedMessage() : ex.getClass().getSimpleName();
			log.log(Level.WARNING, "Cascade delete failed for client " + job.targetClientName(), ex);
			trx.rollback();
		} finally {
			trx.close();
		}
		Duration sqlDuration = Duration.ofNanos(Math.max(0L, System.nanoTime() - startNanos));

		Duration vacuumDuration = null;
		if (!error && job.runVacuum() && !modifiedTables.isEmpty()) {
			long vacuumStartNanos = System.nanoTime();
			if (runVacuumAnalyze(modifiedTables)) {
				vacuumDuration = Duration.ofNanos(Math.max(0L, System.nanoTime() - vacuumStartNanos));
			}
		}
		Duration totalDuration = Duration.ofNanos(Math.max(0L, System.nanoTime() - startNanos));

		RUNNING_CLIENT_JOBS.remove(job.targetClientId());

		String durationLine = buildDurationText(ctx, totalDuration, sqlDuration, vacuumDuration);
		String countsLine = Msg.parseTranslation(ctx,
				"@AD_Table_ID@: #" + totalTable
				+ " @Updated@: #" + totalUpdate
				+ " @Deleted@: #" + totalDelete);

		if (log.isLoggable(Level.INFO)) {
			log.info(job.formTitle() + " [" + job.targetClientName() + "] "
					+ (error ? "ERROR: " + errorMsg + " | " : "")
					+ countsLine + " | " + durationLine);
		}

		notifyUser(job, error, errorMsg, countsLine, durationLine, logPlain.toString());

		String dialogSummaryHtml = new StringBuilder()
				.append(' ').append(escapeHtml(countsLine))
				.append("<br> ").append(escapeHtml(durationLine))
				.append("<br><br>").append(logHtml)
				.toString();
		String errorDialogMsg = errorMsg != null
				? errorMsg + "\n" + durationLine
				: durationLine;

		refreshFormIfAlive(job, error, dialogSummaryHtml, errorDialogMsg);
	}

	private static String buildDurationText(Properties ctx, Duration totalDuration, Duration sqlDuration, Duration vacuumDuration) {
		StringBuilder sb = new StringBuilder()
				.append(Msg.translate(ctx, "Duration")).append(": ").append(formatDuration(totalDuration));
		if (vacuumDuration != null) {
			sb.append(" (SQL: ").append(formatDuration(sqlDuration))
					.append(" | VACUUM: ").append(formatDuration(vacuumDuration)).append(')');
		}
		return sb.toString();
	}

	private static MClient resolveMailClient(Properties ctx, CascadeDeleteJob job) {
		MClient sessionClient = MClient.get(ctx, job.sessionClientId());
		if (sessionClient != null && !Util.isEmpty(sessionClient.getSMTPHost(), true)) {
			return sessionClient;
		}
		MUser user = MUser.get(ctx, job.adUserId());
		if (user != null && user.getAD_Client_ID() != job.sessionClientId()) {
			MClient userClient = MClient.get(ctx, user.getAD_Client_ID());
			if (userClient != null && !Util.isEmpty(userClient.getSMTPHost(), true)) {
				return userClient;
			}
		}
		MClient targetClient = MClient.get(ctx, job.targetClientId());
		if (targetClient != null && !Util.isEmpty(targetClient.getSMTPHost(), true)) {
			return targetClient;
		}
		return sessionClient;
	}

	private static void notifyUser(
			CascadeDeleteJob job,
			boolean error,
			String errorMsg,
			String countsLine,
			String durationLine,
			String logPlain) {
		Properties ctx = job.ctx();
		String notificationType = job.notificationType();
		boolean sendEmail = MUser.NOTIFICATIONTYPE_EMail.equals(notificationType)
				|| MUser.NOTIFICATIONTYPE_EMailPlusNotice.equals(notificationType);
		boolean createNotice = MUser.NOTIFICATIONTYPE_Notice.equals(notificationType)
				|| MUser.NOTIFICATIONTYPE_EMailPlusNotice.equals(notificationType);

		String statusKey = error ? "DeleteError" : (job.commit() ? "DeleteSuccess" : "Test");
		String statusText = Msg.getCleanMsg(ctx, statusKey);
		String subject = job.formTitle() + " [" + job.targetClientName() + "] - " + statusText;

		StringBuilder plainReport = new StringBuilder()
				.append(subject).append('\n')
				.append(countsLine).append('\n')
				.append(durationLine).append('\n');
		if (error && !Util.isEmpty(errorMsg, true)) {
			plainReport.append('\n').append(errorMsg).append('\n');
		}
		if (!logPlain.isEmpty()) {
			plainReport.append('\n').append(logPlain);
		}

		StringBuilder htmlReport = new StringBuilder()
				.append("<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><title>")
				.append(escapeHtml(subject))
				.append("</title></head><body>")
				.append("<h3>").append(escapeHtml(subject)).append("</h3>")
				.append("<p>").append(escapeHtml(countsLine))
				.append("<br>").append(escapeHtml(durationLine)).append("</p>");
		if (error && !Util.isEmpty(errorMsg, true)) {
			htmlReport.append("<p><b>").append(escapeHtml(errorMsg)).append("</b></p>");
		}
		if (!logPlain.isEmpty()) {
			htmlReport.append("<hr><pre>").append(escapeHtml(logPlain)).append("</pre>");
		}
		htmlReport.append("</body></html>");
		String fullHtmlReport = htmlReport.toString();

		if (sendEmail) {
			boolean emailSent = false;
			Path tempLogFile = null;
			try {
				MClient mailClient = resolveMailClient(ctx, job);
				if (mailClient != null) {
					tempLogFile = Files.createTempFile("CascadeDeleteLog_", ".html");
					Files.writeString(tempLogFile, fullHtmlReport, StandardCharsets.UTF_8);
					List<File> attachments = List.of(tempLogFile.toFile());
					emailSent = mailClient.sendEMailAttachments(job.adUserId(), subject, fullHtmlReport, attachments, true);
				}
			} catch (Exception mailEx) {
				log.log(Level.WARNING, "Failed to send cascade delete notification email", mailEx);
			} finally {
				if (tempLogFile != null) {
					try {
						Files.deleteIfExists(tempLogFile);
					} catch (Exception ignore) {
					}
				}
			}
			if (!emailSent && !createNotice) {
				log.warning("Email notification could not be delivered for AD_User_ID=" + job.adUserId()
						+ "; falling back to System Notice (AD_Note).");
				createNotice = true;
			}
		}

		if (createNotice) {
			try {
				MNote note = new MNote(ctx, "BackgroundJob", job.adUserId(), job.sessionClientId(), job.sessionOrgId(), null);
				note.setRecord(MClient.Table_ID, job.targetClientId());
				note.setReference(truncate(job.targetClientName() + " - " + statusText, NOTE_REFERENCE_MAX_LENGTH));
				note.setTextMsg(truncate(plainReport.toString(), NOTE_TEXT_MAX_LENGTH));
				note.saveEx();

				try {
					MAttachment attachment = note.createAttachment();
					attachment.addEntry("CascadeDeleteLog.html", fullHtmlReport.getBytes(StandardCharsets.UTF_8));
					attachment.saveEx();
				} catch (Exception attachEx) {
					log.log(Level.WARNING, "Could not attach CascadeDeleteLog.html to AD_Note_ID=" + note.getAD_Note_ID(), attachEx);
				}
			} catch (Exception noteEx) {
				log.log(Level.SEVERE, "Failed to create completion AD_Note for AD_User_ID=" + job.adUserId(), noteEx);
			}
		}
	}

	private static void refreshFormIfAlive(CascadeDeleteJob job, boolean error, String dialogSummaryHtml, String errorDialogMsg) {
		Desktop desktop = job.desktopRef().get();
		WDelete controller = job.controllerRef().get();
		if (desktop == null || !desktop.isAlive() || controller == null) {
			return;
		}
		try {
			new ServerPushTemplate(desktop).executeAsync(() -> {
				if (controller.form.getPage() == null) {
					return;
				}
				if (!error && job.commit() && Objects.equals(controller.clientId, job.targetClientId())) {
					controller.generateTable(controller.clientId);
				} else {
					controller.setStatus();
				}
				if (error) {
					Dialog.error(controller.form.getWindowNo(), "DeleteError", errorDialogMsg);
				} else {
					Dialog.info(controller.form.getWindowNo(), job.commit() ? "DeleteSuccess" : "Test", dialogSummaryHtml);
				}
			});
		} catch (Exception pushEx) {
			if (log.isLoggable(Level.FINE))
				log.fine("Desktop no longer available for UI refresh: " + pushEx.getMessage());
		}
	}

	private static String truncate(String value, int maxLength) {
		if (value == null || value.length() <= maxLength) {
			return value;
		}
		return value.substring(0, maxLength - 3) + "...";
	}

	private static String escapeHtml(String text) {
		if (text == null || text.isEmpty()) {
			return "";
		}
		return text.replace("&", "&amp;")
				.replace("<", "&lt;")
				.replace(">", "&gt;")
				.replace("\"", "&quot;");
	}

	/**
	 * Close the active form window.
	 */
	public void dispose() {
		SessionManager.getAppDesktop().closeActiveWindow();
	}

	private void generateTree(int selectedTableID, int clientID) {
		if (selectedTableID <= 0 || clientID <= 0) {
			Dialog.error(form.getWindowNo(), "ParameterError", "Table or Client cannot be Null.");
			return;
		}

		MTable table = MTable.get(Env.getCtx(), selectedTableID);
		String tableName = table.getTableName();
		if (visitedTables.contains(tableName)) {
			return;
		}

		DeleteEntitiesModel data = new DeleteEntitiesModel(tableName, true, clientID);
		String[] keyColumns = table.getKeyColumns();
		if (keyColumns.length > 0) {
			data.setJoinColumn(keyColumns[0]);
		}
		data.setWhereClause(" " + tableName + "." + MTable.COLUMNNAME_AD_Client_ID + "=?");

		visitedTables.add(tableName);

		Label nodeLabel = new Label(tableName);
		nodeLabel.setStyle("font-weight: bold;");
		Div div = new Div();
		div.setStyle("display:inline;");
		div.appendChild(nodeLabel);

		Treeitem rootTreeItem = new Treeitem();
		rootTreeItem.setValue(data);

		Treerow treerow = new Treerow();
		rootTreeItem.appendChild(treerow);
		Treecell treecell = new Treecell();
		treerow.appendChild(treecell);
		treecell.appendChild(div);

		Treechildren rootTreeItemChild = new Treechildren();
		rootTreeItem.appendChild(rootTreeItemChild);
		rootTreeChild.appendChild(rootTreeItem);

		createNodes(data, rootTreeItemChild);
	}

	private Set<Integer> getTransactionTableIds() {
		if (trxTableIdsCache != null) {
			return trxTableIdsCache;
		}
		Set<Integer> trxTables = new HashSet<>();
		final String sql = "SELECT DISTINCT t." + MTab.COLUMNNAME_AD_Table_ID
				+ " FROM " + MWindow.Table_Name + " w"
				+ " JOIN " + MTab.Table_Name + " t ON t." + MTab.COLUMNNAME_AD_Window_ID + "=w." + MWindow.COLUMNNAME_AD_Window_ID
				+ " WHERE w." + MWindow.COLUMNNAME_WindowType + "=?"
				+ " AND t." + MTab.COLUMNNAME_IsActive + "='Y'"
				+ " AND w." + MWindow.COLUMNNAME_IsActive + "='Y'";
		PreparedStatement pstmt = null;
		ResultSet rs = null;
		try {
			pstmt = DB.prepareStatement(sql, null);
			pstmt.setString(1, MWindow.WINDOWTYPE_Transaction);
			rs = pstmt.executeQuery();
			while (rs.next()) {
				trxTables.add(rs.getInt(1));
			}
		} catch (SQLException e) {
			log.log(Level.WARNING, "Failed to preload transaction window tables", e);
		} finally {
			DB.close(rs, pstmt);
		}
		trxTableIdsCache = trxTables;
		return trxTableIdsCache;
	}

	@Override
	public ADForm getForm() {
		return form;
	}

	private Map<String, Integer> fetchTableCounts(List<DeleteEntitiesModel> models) {
		Map<String, Integer> counts = new HashMap<>(models.size());
		for (int start = 0; start < models.size(); start += BATCH_COUNT_SIZE) {
			List<DeleteEntitiesModel> chunk = models.subList(start, Math.min(start + BATCH_COUNT_SIZE, models.size()));
			StringBuilder unionSql = new StringBuilder();
			for (int i = 0; i < chunk.size(); i++) {
				if (i > 0) {
					unionSql.append(" UNION ALL ");
				}
				DeleteEntitiesModel dem = chunk.get(i);
				unionSql.append("SELECT ").append(i).append(" AS idx, COUNT(*) AS cnt FROM ")
						.append(dem.getTableName()).append(" WHERE ").append(dem.getWhereClause());
			}

			PreparedStatement pstmt = null;
			ResultSet rs = null;
			try {
				pstmt = DB.prepareStatement(unionSql.toString(), null);
				int paramIndex = 1;
				for (DeleteEntitiesModel dem : chunk) {
					int paramCount = dem.getParameterCount();
					for (int p = 0; p < paramCount; p++) {
						pstmt.setInt(paramIndex++, dem.getClientId());
					}
				}
				rs = pstmt.executeQuery();
				while (rs.next()) {
					int idx = rs.getInt(1);
					int cnt = rs.getInt(2);
					if (cnt > 0 && idx >= 0 && idx < chunk.size()) {
						counts.put(chunk.get(idx).getTableName(), cnt);
					}
				}
			} catch (SQLException batchEx) {
				DB.close(rs, pstmt);
				rs = null;
				pstmt = null;
				for (DeleteEntitiesModel dem : chunk) {
					try {
						int cnt = dem.getCount();
						if (cnt > 0) {
							counts.put(dem.getTableName(), cnt);
						}
					} catch (Exception singleEx) {
						if (log.isLoggable(Level.WARNING))
							log.warning("Skipping table count for " + dem.getTableName() + ": " + singleEx.getMessage());
					}
				}
			} finally {
				DB.close(rs, pstmt);
			}
		}
		return counts;
	}

	private void generateTable(int selectedClientId) {
		clearTree();
		m_selected = 0;
		tableCountMap.clear();

		if (m_tableListbox.getModel() != null) {
			m_tableListbox.getModel().removeTableModelListener(this);
		}
		m_tableListbox.clear();

		List<String> columnNames = List.of(
				Msg.getMsg(Env.getCtx(), "Select"),
				Msg.translate(Env.getCtx(), MTable.COLUMNNAME_TableName),
				Msg.translate(Env.getCtx(), "Counter"),
				Msg.translate(Env.getCtx(), "TrxName"));

		List<MTable> tables = new Query(Env.getCtx(), MTable.Table_Name,
				MTable.COLUMNNAME_IsView + "=? AND " + MTable.COLUMNNAME_AccessLevel + "<>?", null)
				.setParameters(false, MTable.ACCESSLEVEL_SystemOnly)
				.setOnlyActiveRecords(true)
				.setOrderBy(MTable.COLUMNNAME_TableName)
				.list();

		List<DeleteEntitiesModel> candidateModels = new ArrayList<>(tables.size());
		for (MTable table : tables) {
			String tableName = table.getTableName();
			if (!IDENTIFIER_PATTERN.matcher(tableName).matches()) {
				continue;
			}
			DeleteEntitiesModel dem = new DeleteEntitiesModel(tableName, true, selectedClientId);
			dem.setWhereClause(" " + tableName + "." + MTable.COLUMNNAME_AD_Client_ID + "=?");
			candidateModels.add(dem);
		}

		tableCountMap.putAll(fetchTableCounts(candidateModels));
		Set<Integer> trxTableIds = getTransactionTableIds();

		List<List<Object>> data = new ArrayList<>(tableCountMap.size());
		for (MTable table : tables) {
			String tableName = table.getTableName();
			Integer cnt = tableCountMap.get(tableName);
			if (cnt != null && cnt > 0) {
				boolean isTrx = trxTableIds.contains(table.getAD_Table_ID());
				List<Object> line = new ArrayList<>(4);
				line.add(Boolean.FALSE);
				line.add(tableName);
				line.add(cnt);
				line.add(isTrx);
				data.add(line);
			}
		}

		ListModelTable tableModel = new ListModelTable(data);
		tableModel.addTableModelListener(this);
		m_tableListbox.setData(tableModel, columnNames);

		m_tableListbox.setColumnClass(0, Boolean.class, false);
		m_tableListbox.setColumnClass(1, String.class, true);
		m_tableListbox.setColumnClass(2, Integer.class, true);
		m_tableListbox.setColumnClass(3, Boolean.class, true);

		setStatus();
	}

	private void clearTree() {
		visitedTables.clear();
		tree.clear();
		if (tree.getTreechildren() != null) {
			tree.removeChild(tree.getTreechildren());
		}
		rootTreeChild = new Treechildren();
		tree.appendChild(rootTreeChild);
	}

	private void setStatus() {
		statusBar.getChildren().clear();
		int totalTables = m_tableListbox.getModel() != null ? m_tableListbox.getModel().getSize() : 0;
		StringBuilder statusText = new StringBuilder()
				.append(Msg.getElement(Env.getCtx(), MTable.COLUMNNAME_AD_Table_ID)).append(": ").append(totalTables)
				.append(" / ").append(Msg.getMsg(Env.getCtx(), "Selected")).append(": ").append(m_selected);
		if (clientId != null && RUNNING_CLIENT_JOBS.containsKey(clientId)) {
			statusText.append(" | ").append(Msg.getCleanMsg(Env.getCtx(), "Processing"));
		}
		statusBar.appendChild(new Label(statusText.toString()));
	}

	@Override
	public void tableChanged(WTableModelEvent e) {
		int row = e.getFirstRow();
		if (row < 0 || !(e.getModel() instanceof ListModelTable model)) {
			return;
		}

		clearTree();
		m_selected = 0;
		for (int i = 0; i < model.getSize(); i++) {
			if (Boolean.TRUE.equals(model.getDataAt(i, 0)) && clientId != null) {
				String tableName = (String) model.getDataAt(i, 1);
				MTable table = MTable.get(Env.getCtx(), tableName);
				generateTree(table.getAD_Table_ID(), clientId);
				m_selected++;
			}
		}
		setStatus();
	}

	private int getCountFromModel(String tableName) {
		return tableCountMap.getOrDefault(tableName, 0);
	}

}
