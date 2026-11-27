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
package org.adempiere.util;

import java.util.Arrays;
import java.util.Collection;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.logging.Level;

import org.compiere.model.I_AD_Attribute;
import org.compiere.model.I_AD_Attribute_Value;
import org.compiere.model.I_AD_PInstance_Log;
import org.compiere.model.I_T_Report;
import org.compiere.model.I_T_ReportStatement;
import org.compiere.model.MPInstance;
import org.compiere.util.CLogger;
import org.compiere.util.DB;
import org.compiere.util.Trx;

/**
 * Model representing a table node in the cascade delete dependency tree.
 */
public class DeleteEntitiesModel {

	private static final CLogger log = CLogger.getCLogger(DeleteEntitiesModel.class);

	private final boolean mandatoryLink;
	private final String tableName;
	private final int clientId;
	private String joinColumn;
	private String whereClause;

	/**
	 * @param tableName     target database table name
	 * @param mandatoryLink true to delete matching rows, false to nullify foreign key column
	 * @param clientId      AD_Client_ID to filter records
	 */
	public DeleteEntitiesModel(String tableName, boolean mandatoryLink, int clientId) {
		this.tableName = tableName;
		this.mandatoryLink = mandatoryLink;
		this.clientId = clientId;
	}

	/**
	 * @return table name
	 */
	public String getTableName() {
		return tableName;
	}

	/**
	 * @return true if the foreign key link is mandatory (rows must be deleted)
	 */
	public boolean isMandatoryLink() {
		return mandatoryLink;
	}

	/**
	 * @return AD_Client_ID
	 */
	public int getClientId() {
		return clientId;
	}

	/**
	 * @return SQL WHERE clause
	 */
	public String getWhereClause() {
		return whereClause;
	}

	/**
	 * Set WHERE clause, adapting client filter for system/temporary tables without direct AD_Client_ID.
	 *
	 * @param whereClause SQL WHERE clause
	 */
	public void setWhereClause(String whereClause) {
		if (whereClause != null && tableName != null) {
			String clientClause = tableName + "." + MPInstance.COLUMNNAME_AD_Client_ID + "=?";
			whereClause = switch (tableName) {
				case I_T_Report.Table_Name, I_T_ReportStatement.Table_Name, I_AD_PInstance_Log.Table_Name ->
					whereClause.replace(clientClause,
						tableName + "." + MPInstance.COLUMNNAME_AD_PInstance_ID
							+ " IN (SELECT " + MPInstance.COLUMNNAME_AD_PInstance_ID
							+ " FROM " + MPInstance.Table_Name
							+ " WHERE " + MPInstance.COLUMNNAME_AD_Client_ID + "=?)");
				case I_AD_Attribute_Value.Table_Name ->
					whereClause.replace(clientClause,
						tableName + "." + I_AD_Attribute.COLUMNNAME_AD_Attribute_ID
							+ " IN (SELECT " + I_AD_Attribute.COLUMNNAME_AD_Attribute_ID
							+ " FROM " + I_AD_Attribute.Table_Name
							+ " WHERE " + I_AD_Attribute.COLUMNNAME_AD_Client_ID + "=?)");
				default -> whereClause;
			};
		}
		this.whereClause = whereClause;
	}

	/**
	 * @return foreign key join column name
	 */
	public String getJoinColumn() {
		return joinColumn;
	}

	/**
	 * @param joinColumn foreign key join column name
	 */
	public void setJoinColumn(String joinColumn) {
		this.joinColumn = joinColumn;
	}

	/**
	 * @return number of bind parameter placeholders ('?') in the current WHERE clause
	 */
	public int getParameterCount() {
		if (whereClause == null || whereClause.isEmpty()) {
			return 0;
		}
		int count = 0;
		for (int i = 0; i < whereClause.length(); i++) {
			if (whereClause.charAt(i) == '?') {
				count++;
			}
		}
		return count;
	}

	private Object[] buildClientParameters() {
		int paramCount = getParameterCount();
		if (paramCount == 0) {
			return new Object[0];
		}
		Object[] params = new Object[paramCount];
		Arrays.fill(params, clientId);
		return params;
	}

	/**
	 * @return matching record count outside a transaction
	 */
	public int getCount() {
		return getCount(null);
	}

	/**
	 * @param trxName transaction name
	 * @return matching record count
	 */
	public int getCount(String trxName) {
		String sql = "SELECT COUNT(*) FROM " + tableName + " WHERE " + whereClause;
		return DB.getSQLValueEx(trxName, sql, buildClientParameters());
	}

	/**
	 * Delete matching records within the given transaction.
	 *
	 * @param trx transaction
	 * @return number of deleted rows
	 */
	public int delete(Trx trx) {
		return delete(trx != null ? trx.getTrxName() : null);
	}

	/**
	 * Delete matching records within the given transaction name.
	 *
	 * @param trxName transaction name
	 * @return number of deleted rows
	 */
	public int delete(String trxName) {
		String sql = "DELETE FROM " + tableName + " WHERE " + whereClause;
		if (log.isLoggable(Level.FINE))
			log.fine("Deleting: " + sql);
		int count = DB.executeUpdateEx(sql, buildClientParameters(), trxName);
		if (log.isLoggable(Level.FINE))
			log.fine("Deleted: " + count + " FROM " + tableName);
		return count;
	}

	/**
	 * Nullify the foreign key column on matching records within the given transaction.
	 *
	 * @param trx transaction
	 * @return number of updated rows
	 */
	public int update(Trx trx) {
		return update(trx != null ? trx.getTrxName() : null);
	}

	/**
	 * Nullify the foreign key column on matching records within the given transaction name.
	 *
	 * @param trxName transaction name
	 * @return number of updated rows
	 */
	public int update(String trxName) {
		return update(trxName, Objects.requireNonNullElseGet(
				joinColumn != null ? java.util.List.of(joinColumn) : null, java.util.List::of));
	}

	/**
	 * Nullify one or more foreign key columns on matching records in a single table pass.
	 *
	 * @param trxName transaction name
	 * @param columns columns to set to NULL
	 * @return number of updated rows
	 */
	public int update(String trxName, Collection<String> columns) {
		if (columns == null || columns.isEmpty()) {
			return 0;
		}
		StringJoiner setClause = new StringJoiner(", ");
		for (String column : columns) {
			setClause.add(column + "=NULL");
		}
		String sql = "UPDATE " + tableName + " SET " + setClause + " WHERE " + whereClause;
		if (log.isLoggable(Level.FINE))
			log.fine("Updating: " + sql);
		int count = DB.executeUpdateEx(sql, buildClientParameters(), trxName);
		if (log.isLoggable(Level.FINE))
			log.fine("Updated: " + count + " FROM " + tableName);
		return count;
	}

	@Override
	public String toString() {
		return tableName + (joinColumn == null ? "" : "." + joinColumn);
	}

	@Override
	public int hashCode() {
		return Objects.hashCode(tableName);
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (!(obj instanceof DeleteEntitiesModel other))
			return false;
		return Objects.equals(tableName, other.tableName);
	}

}
