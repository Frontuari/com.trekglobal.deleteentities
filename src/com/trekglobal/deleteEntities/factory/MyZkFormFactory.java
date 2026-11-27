/******************************************************************************
 * Copyright (C) 2015 Dirk Niemeyer                                           *
 * Copyright (C) 2015 action 42 GmbH                                          *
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
package com.trekglobal.deleteEntities.factory;

import org.adempiere.webui.factory.AnnotationBasedFormFactory;
import org.adempiere.webui.factory.IFormFactory;
import org.osgi.service.component.annotations.Component;

/**
 * Annotation-based form factory for Cascade Delete Entities.
 *
 * @author a42niem
 */
@Component(
	name = "com.trekglobal.deleteEntities.factory.MyZkFormFactory",
	immediate = true,
	service = IFormFactory.class,
	property = {"service.ranking:Integer=10"}
)
public class MyZkFormFactory extends AnnotationBasedFormFactory {

	/**
	 * Default constructor
	 */
	public MyZkFormFactory() {
	}

	@Override
	protected String[] getPackages() {
		return new String[] {"org.adempiere.webui.apps.form"};
	}

}
