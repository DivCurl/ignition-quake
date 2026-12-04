def onTagChange(initialChange, newValue, previousValue, event, executionCount):
	# The featured player died: an ordinary Ignition script reacting to the game
	if initialChange or newValue.value is None or previousValue is None or previousValue.value is None:
		return
	if not newValue.value or previousValue.value:
		return
	why = system.tag.readBlocking(["[GameQuake]DemoPlant/Line/DownDetail"])[0].value or ""
	payload = {"title": "MAN DOWN", "text": u"Player 1 is down%s. Line tripped." % ((u": " + why.lower()) if why else u"")}
	for s in system.perspective.getSessionInfo(projectFilter="QuakeShowcase"):
		try:
			system.perspective.sendMessage("gameToast", payload, scope="session", sessionId=s.id)
		except:
			pass   # a session closing meanwhile: the others still get theirs
