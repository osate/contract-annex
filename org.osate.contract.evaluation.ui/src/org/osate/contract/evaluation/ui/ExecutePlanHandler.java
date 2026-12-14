/*******************************************************************************
 * Assurance Contract Annex Plugin for OSATE
 * Copyright 2023 Carnegie Mellon University.
 * NO WARRANTY. THIS CARNEGIE MELLON UNIVERSITY AND SOFTWARE ENGINEERING INSTITUTE
 * MATERIAL IS FURNISHED ON AN "AS-IS" BASIS. CARNEGIE MELLON UNIVERSITY MAKES NO
 * WARRANTIES OF ANY KIND, EITHER EXPRESSED OR IMPLIED, AS TO ANY MATTER INCLUDING, BUT
 * NOT LIMITED TO, WARRANTY OF FITNESS FOR PURPOSE OR MERCHANTABILITY, EXCLUSIVITY, OR
 * RESULTS OBTAINED FROM USE OF THE MATERIAL. CARNEGIE MELLON UNIVERSITY DOES NOT MAKE
 * ANY WARRANTY OF ANY KIND WITH RESPECT TO FREEDOM FROM PATENT, TRADEMARK, OR COPYRIGHT
 * INFRINGEMENT.
 * Released under a BSD (SEI)-style license, please see license.txt or contact
 * permission@sei.cmu.edu for full terms.
 * [DISTRIBUTION STATEMENT A] This material has been approved for public release and
 * unlimited distribution.  Please see Copyright notice for non-US Government use and
 * distribution.
 * Carnegie Mellon® is registered in the U.S. Patent and Trademark Office by Carnegie
 * Mellon University.
 * This Software includes and/or makes use of the following Third-Party Software subject
 * to its own license:
 * 1. Z3 (https://github.com/Z3Prover/z3/blob/master/LICENSE.txt) Copyright Microsoft
 * Corporation.
 * 2. Eclipse (https://www.eclipse.org/legal/epl-2.0/) Copyright 2000, 2023 Eclipse
 * contributors and others.
 * DM23-0575
 *******************************************************************************/
package org.osate.contract.evaluation.ui;

import java.io.PrintStream;
import java.util.Arrays;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
//import org.eclipse.core.internal.resources.Resource;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.resources.WorkspaceJob;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.Status;
import org.eclipse.ease.service.IScriptService;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.console.ConsolePlugin;
import org.eclipse.ui.console.IConsole;
import org.eclipse.ui.console.IConsoleConstants;
import org.eclipse.ui.console.MessageConsole;
import org.eclipse.ui.handlers.HandlerUtil;
import org.osate.aadl2.ComponentImplementation;
import org.osate.aadl2.DefaultAnnexSubclause;
import org.osate.aadl2.instance.ComponentInstance;
import org.osate.aadl2.instance.SystemInstance;
import org.osate.aadl2.modelsupport.EObjectURIWrapper;
import org.osate.aadl2.modelsupport.resources.OsateResourceUtil;
import org.osate.contract.contract.ContractSubclause;
import org.osate.contract.contract.VerificationPlan;
import org.osate.contract.execution.ContractProcessor;

public class ExecutePlanHandler extends AbstractHandler {

	public static ComponentInstance getVerificationPlanTargetInstance(VerificationPlan plan) {
		SystemInstance[] result = new SystemInstance[] { null };
		try {
			ResourcesPlugin.getWorkspace().getRoot().accept(proxy -> {
				if (proxy.getType() == IResource.FILE && proxy.getName().endsWith(".aaxl2")) { // cheap pre-filter
					IFile f = (IFile) proxy.requestResource();
					Resource resource;
					try {
						resource = new ResourceSetImpl().getResource(OsateResourceUtil.toResourceURI(f), true);
					} catch (Exception e) {
						// keep going
						return true;
					}
					EObject obj = resource.getContents().get(0);
					if (obj instanceof SystemInstance) {
						SystemInstance component = (SystemInstance) obj;
						ComponentImplementation compimpl = component.getComponentImplementation();
						String compfullname = compimpl.getQualifiedName();
						ComponentImplementation plan_component = plan.getComponentImplementation();
						String plancompfullname = plan_component.getQualifiedName();
						if (compfullname.equalsIgnoreCase(plancompfullname)) {
							result[0] = component;
							throw new CoreException(Status.CANCEL_STATUS); // stop the whole walk
						}
					}
				}
				return true; // keep descending
			}, IResource.NONE);
		} catch (CoreException e) {
			if (e.getStatus() != Status.CANCEL_STATUS) {
				Platform.getLog(AbstractHandler.class).log(e.getStatus());
			}
		}
		return result[0];
	}

	public static VerificationPlan getVerificationPlan(ComponentInstance component, ContractProcessor processor) {
		var classifier = component.getComponentClassifier();

		if (classifier != null) {
			for (var subclause : ContractProcessor.getAllAnnexSubclauses(classifier)) {
				if (subclause instanceof DefaultAnnexSubclause defaultSubclause
						&& defaultSubclause.getParsedAnnexSubclause() instanceof ContractSubclause contractSubclause) {
					for (var plan : contractSubclause.getVerifyPlans()) {
						return plan;
					}
				}
			}
		}

		return null;
	}

	@Override
	public Object execute(ExecutionEvent event) throws ExecutionException {
		var selection = HandlerUtil.getCurrentStructuredSelection(event).getFirstElement();
		ComponentInstance component;
		if (selection instanceof IFile file) {
			var resource = new ResourceSetImpl().getResource(OsateResourceUtil.toResourceURI(file), true);
			component = (SystemInstance) resource.getContents().get(0);
		} else if (selection instanceof EObjectURIWrapper wrapper) {
			component = (ComponentInstance) new ResourceSetImpl().getEObject(wrapper.getUri(), true);
		} else if (selection instanceof SystemInstance) {
			component = (SystemInstance) selection;
		} else {
			throw new ExecutionException("Unexpected selection: " + selection);
		}
		var scriptService = PlatformUI.getWorkbench().getService(IScriptService.class);
		var processor = new ContractProcessor(component,
				scriptService.getEngineByID("org.eclipse.ease.lang.python.py4j.engine"));
		WorkspaceJob job = new WorkspaceJob("Execute verification plan") {
			@Override
			public IStatus runInWorkspace(IProgressMonitor monitor) throws CoreException {
				Display.getDefault().syncExec(() -> linkConsole(event));

				/**
				 * Dio: To be tested, redirect the verification target to what
				 * 		the plan points to
				 * 		Later we should remove the pointer from the aadl system to the plan
				 * 		and rely only on what the plan points to
				 * */

				VerificationPlan plan = getVerificationPlan(component, processor);
				ComponentInstance target = getVerificationPlanTargetInstance(plan);
				processor.processVerificationPlan(target, false);

				// processor.processVerificationPlan(component, false);
				unlinkConsole();
				return Status.OK_STATUS;
			}
		};
		// job.setRule(ResourcesPlugin.getWorkspace().getRoot());
		job.schedule();
		return null;
	}

	private static final String CONTRACT_CONSOLE = "Contract Console";

	private static PrintStream out;

	private static void linkConsole(ExecutionEvent event) {
		try {
			HandlerUtil.getActiveWorkbenchWindow(event).getActivePage().showView(IConsoleConstants.ID_CONSOLE_VIEW);
		} catch (PartInitException e) {
			ConsolePlugin.log(e);
		}
		var consoleMgr = ConsolePlugin.getDefault().getConsoleManager();
		var console = Arrays.stream(consoleMgr.getConsoles())
				.filter(con -> con.getName().equals(CONTRACT_CONSOLE) && con instanceof MessageConsole)
				.map(MessageConsole.class::cast)
				.findFirst()
				.orElseGet(() -> {
					var con = new MessageConsole(CONTRACT_CONSOLE, null);
					consoleMgr.addConsoles(new IConsole[] { con });
					return con;
				});
		console.clearConsole();
		out = new PrintStream(console.newMessageStream(), true);
		System.setOut(out);
		System.setErr(out);
	}

	private static void unlinkConsole() {
		System.setOut(System.out);
		System.setErr(System.err);
		out.close();
	}
}